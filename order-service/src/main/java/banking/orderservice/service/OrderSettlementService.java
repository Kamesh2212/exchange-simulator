package banking.orderservice.service;

import banking.orderservice.client.PortfolioClient;
import banking.orderservice.dto.external.CashRequest;
import banking.orderservice.dto.external.FillRequest;
import banking.orderservice.dto.external.SharesRequest;
import banking.orderservice.entity.Order;
import banking.orderservice.entity.OrderExecution;
import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderStatus;
import banking.orderservice.repository.OrderExecutionRepository;
import banking.orderservice.repository.OrderRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Applies what the exchange tells us about an order (fills, cancels, rejects) to the order
 * record and the user's portfolio — reliably.
 *
 * A fill is first recorded (unsettled) together with the order update, then settled in
 * portfolio-service. If portfolio-service is unavailable the fill stays unsettled and
 * {@link #retryPending()} settles it later. Every portfolio call carries an Idempotency-Key
 * (the ExecID, or "release:" + order id), so retrying can never apply anything twice.
 */
@Slf4j
@Service
public class OrderSettlementService {

    private static final int SCALE = 4;
    static final Set<OrderStatus> WORKING =
            EnumSet.of(OrderStatus.EXECUTING, OrderStatus.PARTIALLY_FILLED, OrderStatus.PENDING_CANCEL);
    public static final String SESSION_RESET_REASON =
            "Cancelled: the connection to the exchange was reset (resting orders don't survive a reconnect)";

    private final OrderRepository orderRepository;
    private final OrderExecutionRepository executionRepository;
    private final PortfolioClient portfolioClient;
    private final TransactionTemplate tx;

    public OrderSettlementService(OrderRepository orderRepository,
                                  OrderExecutionRepository executionRepository,
                                  PortfolioClient portfolioClient,
                                  PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.executionRepository = executionRepository;
        this.portfolioClient = portfolioClient;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- fills

    public void onFill(UUID orderId, String execId, BigDecimal lastQty, BigDecimal lastPx) {
        onFill(orderId, execId, lastQty, lastPx, BigDecimal.ZERO);
    }

    /** @param fee the exchange fee this order pays for the fill (FIX Commission; 0 if none) */
    public void onFill(UUID orderId, String execId, BigDecimal lastQty, BigDecimal lastPx, BigDecimal fee) {
        BigDecimal feeAmount = fee == null ? BigDecimal.ZERO : fee.setScale(SCALE, RoundingMode.HALF_UP);
        onFillInternal(orderId, execId, lastQty, lastPx, feeAmount);
    }

    private void onFillInternal(UUID orderId, String execId, BigDecimal lastQty, BigDecimal lastPx, BigDecimal fee) {
        if (executionRepository.existsByExecId(execId)) {
            log.info("Duplicate execution {} for order {} ignored", execId, orderId);
            return;
        }

        // 1. record the fill (unsettled) and update the order, under the order's row lock
        record Recorded(Order order, OrderExecution execution, boolean releaseLeftover) {}
        Recorded rec = tx.execute(status -> {
            Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
            if (order == null) return null;
            if (order.isTerminal() && order.getStatus() != OrderStatus.FILLED) {
                // e.g. cancelled after a reconnect, then a late fill: the trade happened, so settle it
                log.warn("Fill {} for order {} which is already {} — settling it anyway", execId, orderId, order.getStatus());
            }
            BigDecimal releaseCash = order.getSide() == OrderSide.BUY ? cashToReleaseForFill(order, lastQty) : null;
            OrderExecution execution = executionRepository.save(OrderExecution.builder()
                    .execId(execId).orderId(orderId).quantity(lastQty).price(lastPx).fee(fee)
                    .releaseCash(releaseCash).settled(false).build());

            BigDecimal filled = order.getFilledQuantity().add(lastQty);
            BigDecimal value = nz(order.getTotalValue()).add(lastQty.multiply(lastPx));
            order.setFilledQuantity(filled);
            order.setFeesPaid(nz(order.getFeesPaid()).add(fee));
            order.setTotalValue(value.setScale(SCALE, RoundingMode.HALF_UP));
            order.setExecutedPrice(value.divide(filled, SCALE, RoundingMode.HALF_UP));
            order.setExecutedAt(LocalDateTime.now());
            if (releaseCash != null) {
                order.setReservedCashReleased(order.getReservedCashReleased().add(releaseCash));
            }
            if (filled.compareTo(order.getQuantity()) >= 0) {
                order.setStatus(OrderStatus.FILLED);
            } else if (!order.isTerminal() && order.getStatus() != OrderStatus.PENDING_CANCEL) {
                order.setStatus(OrderStatus.PARTIALLY_FILLED);
            }
            boolean release = claimLeftoverRelease(order);
            orderRepository.save(order);
            return new Recorded(order, execution, release);
        });
        if (rec == null) {
            log.warn("Fill {} for unknown order {} dropped", execId, orderId);
            return;
        }
        log.info("Order {} fill {} @ {} fee {} (exec {})", orderId, lastQty, lastPx, fee, execId);

        // 2. settle in the portfolio (retried later if this fails)
        settle(rec.order(), rec.execution());
        if (rec.releaseLeftover()) returnLeftover(rec.order());
    }

    /** Sends one recorded fill to portfolio-service. Returns true once it is settled. */
    private boolean settle(Order order, OrderExecution e) {
        try {
            portfolioClient.applyFill(order.getUserId(), e.getExecId(), new FillRequest(
                    order.getSide(), order.getInstrumentId(), order.getSymbol(),
                    e.getQuantity(), e.getPrice(), e.getReleaseCash(), nz(e.getFee())));
            tx.executeWithoutResult(s -> executionRepository.markSettled(e.getExecId()));
            return true;
        } catch (Exception ex) {
            log.error("Fill {} for order {} not settled yet (will retry): {}", e.getExecId(), order.getId(), ex.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------- terminal events

    /** Exchange confirmed the order is no longer working (cancel request, or IOC/MARKET remainder). */
    public void onCancelled(UUID orderId, String reason) {
        finish(orderId, OrderStatus.CANCELLED, reason, false);
    }

    /** Exchange (or we) rejected the order. */
    public void onRejected(UUID orderId, String reason) {
        finish(orderId, OrderStatus.FAILED, reason, true);
    }

    /** The exchange refused our cancel — the order is still working (or has just filled). */
    public void onCancelRejected(UUID orderId, String reason) {
        tx.executeWithoutResult(status -> orderRepository.findByIdForUpdate(orderId).ifPresent(order -> {
            if (order.getStatus() == OrderStatus.PENDING_CANCEL) {
                order.setStatus(order.getFilledQuantity().signum() > 0
                        ? OrderStatus.PARTIALLY_FILLED : OrderStatus.EXECUTING);
                orderRepository.save(order);
            }
        }));
        log.info("Cancel rejected for order {}: {}", orderId, reason);
    }

    /**
     * Our FIX session to the exchange was (re)established. The exchange cancels a broker's resting
     * orders when its session drops (and forgets everything if it restarts), so every order that
     * was working before {@code before} no longer exists there: cancel them here too and give back
     * what they reserved. Returns those orders so the caller can also send cancels, in case one
     * did survive.
     */
    public List<Order> cancelOrdersFromBefore(LocalDateTime before) {
        List<Order> stale = orderRepository.findByStatusInAndCreatedAtBefore(WORKING, before);
        for (Order o : stale) {
            finish(o.getId(), OrderStatus.CANCELLED, SESSION_RESET_REASON, true);
        }
        if (!stale.isEmpty()) log.warn("Exchange session reset: cancelled {} working orders", stale.size());
        return stale;
    }

    private void finish(UUID orderId, OrderStatus terminal, String reason, boolean recordReason) {
        Order finished = tx.execute(status -> {
            Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
            if (order == null) {
                log.warn("{} for unknown order {} dropped", terminal, orderId);
                return null;
            }
            if (order.isTerminal()) {
                return null;   // e.g. fully filled just before the cancel landed
            }
            order.setStatus(terminal);
            if (reason != null && recordReason) {
                order.setFailureReason(reason);
            }
            boolean release = claimLeftoverRelease(order);
            orderRepository.save(order);
            return release ? order : null;
        });
        log.info("Order {} -> {}{}", orderId, terminal, reason != null ? " (" + reason + ")" : "");
        if (finished != null) returnLeftover(finished);
    }

    // ---------------------------------------------------------------- retries

    /**
     * Settles fills and returns leftover reservations that failed earlier (portfolio-service was
     * down, a timeout, ...). Run periodically; safe to run any time thanks to idempotency keys.
     */
    public void retryPending() {
        for (OrderExecution e : executionRepository.findTop100BySettledFalseOrderByExecutedAtAsc()) {
            orderRepository.findById(e.getOrderId()).ifPresent(order -> {
                if (settle(order, e)) log.info("Fill {} settled on retry", e.getExecId());
            });
        }
        for (Order order : orderRepository.findTop100ByReservationReleasedTrueAndReservationReturnedFalse()) {
            returnLeftover(order);
        }
    }

    // ---------------------------------------------------------------- reservations

    // BUY: each fill consumes its pro-rata share of the cash reserved for the order
    private static BigDecimal cashToReleaseForFill(Order order, BigDecimal lastQty) {
        if (order.getReservedCash() == null) return BigDecimal.ZERO;
        BigDecimal perUnit = order.getReservedCash().divide(order.getQuantity(), 8, RoundingMode.HALF_UP);
        BigDecimal share = perUnit.multiply(lastQty).setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal remaining = order.getReservedCash().subtract(order.getReservedCashReleased());
        return share.min(remaining).max(BigDecimal.ZERO);
    }

    /** Marks (inside the lock) that the order's leftover reservation is due back, so it's claimed once. */
    private static boolean claimLeftoverRelease(Order order) {
        if (!order.isTerminal() || order.isReservationReleased()) return false;
        order.setReservationReleased(true);
        return true;
    }

    /**
     * Hands back whatever the order still has reserved; marks it returned once confirmed.
     * Order-independent with the order's fills: the leftover already excludes every recorded
     * fill's share (cash: reservedCashReleased; shares: filledQuantity), and each fill releases
     * exactly its own share when settled — so the totals are exact whichever lands first.
     */
    void returnLeftover(Order order) {
        if (releaseLeftover(order, "release:" + order.getId())) {
            tx.executeWithoutResult(s -> orderRepository.findByIdForUpdate(order.getId()).ifPresent(o -> {
                o.setReservationReturned(true);
                orderRepository.save(o);
            }));
        }
    }

    /** @return true if nothing was left or portfolio-service confirmed the release */
    public boolean releaseLeftover(Order order, String idempotencyKey) {
        try {
            if (order.getSide() == OrderSide.BUY) {
                BigDecimal leftover = nz(order.getReservedCash()).subtract(order.getReservedCashReleased());
                if (leftover.signum() > 0) {
                    portfolioClient.releaseCash(order.getUserId(), idempotencyKey, new CashRequest(leftover));
                }
            } else {
                BigDecimal leftover = order.getQuantity().subtract(order.getFilledQuantity());
                if (leftover.signum() > 0) {
                    portfolioClient.releaseShares(order.getUserId(), idempotencyKey,
                            new SharesRequest(order.getSymbol(), leftover));
                }
            }
            return true;
        } catch (Exception e) {
            log.error("Leftover reservation of order {} not returned yet (will retry): {}", order.getId(), e.getMessage());
            return false;
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
