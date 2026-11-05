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
import java.util.UUID;

/**
 * Applies what the exchange tells us about an order (fills, cancels, rejects) to the
 * order record and the user's portfolio.
 *
 * Ordering of side effects for a fill:
 *   1. ExecID already recorded?  -> duplicate report, ignore.
 *   2. settle in portfolio-service (atomic there: release reservation, move cash + shares).
 *   3. record the execution and update the order, under a row lock on the order.
 * When an order reaches a terminal state, whatever is still reserved for it is released.
 */
@Slf4j
@Service
public class OrderSettlementService {

    private static final int SCALE = 4;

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
        if (executionRepository.existsByExecId(execId)) {
            log.info("Duplicate execution {} for order {} ignored", execId, orderId);
            return;
        }
        Order snapshot = orderRepository.findById(orderId).orElse(null);
        if (snapshot == null) {
            log.warn("Fill {} for unknown order {} dropped", execId, orderId);
            return;
        }

        BigDecimal releaseCash = snapshot.getSide() == OrderSide.BUY
                ? cashToReleaseForFill(snapshot, lastQty)
                : null;

        // 2. money and shares move first; if this throws, nothing is recorded
        portfolioClient.applyFill(snapshot.getUserId(), new FillRequest(
                snapshot.getSide(), snapshot.getInstrumentId(), snapshot.getSymbol(),
                lastQty, lastPx, releaseCash));

        // 3. record + update order
        Order finished = tx.execute(status -> {
            Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow();
            executionRepository.save(OrderExecution.builder()
                    .execId(execId).orderId(orderId).quantity(lastQty).price(lastPx).build());

            BigDecimal filled = order.getFilledQuantity().add(lastQty);
            BigDecimal value = nz(order.getTotalValue()).add(lastQty.multiply(lastPx));
            order.setFilledQuantity(filled);
            order.setTotalValue(value.setScale(SCALE, RoundingMode.HALF_UP));
            order.setExecutedPrice(value.divide(filled, SCALE, RoundingMode.HALF_UP));
            order.setExecutedAt(LocalDateTime.now());
            if (releaseCash != null) {
                order.setReservedCashReleased(order.getReservedCashReleased().add(releaseCash));
            }

            if (filled.compareTo(order.getQuantity()) >= 0) {
                order.setStatus(OrderStatus.FILLED);
            } else if (order.getStatus() != OrderStatus.PENDING_CANCEL) {
                order.setStatus(OrderStatus.PARTIALLY_FILLED);
            }
            orderRepository.save(order);
            return claimLeftoverRelease(order) ? order : null;
        });

        log.info("Order {} fill {} @ {} (exec {})", orderId, lastQty, lastPx, execId);
        if (finished != null) releaseLeftover(finished);
    }

    // ---------------------------------------------------------------- terminal events

    /** Exchange confirmed the order is no longer working (cancel request, or IOC/MARKET remainder). */
    public void onCancelled(UUID orderId, String reason) {
        finish(orderId, OrderStatus.CANCELLED, reason);
    }

    /** Exchange (or we) rejected the order. */
    public void onRejected(UUID orderId, String reason) {
        finish(orderId, OrderStatus.FAILED, reason);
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

    private void finish(UUID orderId, OrderStatus terminal, String reason) {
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
            if (reason != null && terminal == OrderStatus.FAILED) {
                order.setFailureReason(reason);
            }
            orderRepository.save(order);
            return claimLeftoverRelease(order) ? order : null;
        });
        log.info("Order {} -> {}{}", orderId, terminal, reason != null ? " (" + reason + ")" : "");
        if (finished != null) releaseLeftover(finished);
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

    /** Marks the order's leftover reservation as released (inside the lock) so it happens once. */
    private static boolean claimLeftoverRelease(Order order) {
        if (!order.isTerminal() || order.isReservationReleased()) return false;
        order.setReservationReleased(true);
        return true;
    }

    /** Hands back whatever the order still has reserved. Called after commit, outside the lock. */
    public void releaseLeftover(Order order) {
        try {
            if (order.getSide() == OrderSide.BUY) {
                BigDecimal leftover = nz(order.getReservedCash()).subtract(order.getReservedCashReleased());
                if (leftover.signum() > 0) {
                    portfolioClient.releaseCash(order.getUserId(), new CashRequest(leftover));
                }
            } else {
                BigDecimal leftover = order.getQuantity().subtract(order.getFilledQuantity());
                if (leftover.signum() > 0) {
                    portfolioClient.releaseShares(order.getUserId(),
                            new SharesRequest(order.getSymbol(), leftover));
                }
            }
        } catch (Exception e) {
            // reservation stays held — visible as reservedCash / reservedQuantity in the portfolio
            log.error("Failed to release leftover reservation for order {}: {}", order.getId(), e.getMessage(), e);
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
