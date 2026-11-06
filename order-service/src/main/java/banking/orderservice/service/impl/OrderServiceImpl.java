package banking.orderservice.service.impl;

import banking.orderservice.client.InstrumentClient;
import banking.orderservice.client.MarketDataClient;
import banking.orderservice.client.PortfolioClient;
import banking.orderservice.dto.external.*;
import banking.orderservice.dto.request.PlaceOrderRequest;
import banking.orderservice.dto.response.OrderResponse;
import banking.orderservice.entity.Order;
import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderStatus;
import banking.orderservice.entity.enums.OrderType;
import banking.orderservice.entity.enums.TimeInForce;
import banking.orderservice.exception.InsufficientFundsException;
import banking.orderservice.exception.OrderExecutionException;
import banking.orderservice.exception.ResourceNotFoundException;
import banking.orderservice.fix.FixClient;
import banking.orderservice.repository.OrderRepository;
import banking.orderservice.service.OrderService;
import banking.orderservice.service.OrderSettlementService;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Order entry and cancellation.
 *
 * Placing an order reserves what it could spend in the portfolio first (cash for a BUY,
 * shares for a SELL), so concurrent orders can never over-commit an account. The order is
 * sent to the exchange only after it is committed; fills, cancels and rejects coming back
 * are applied by {@link OrderSettlementService}.
 */
@Slf4j
@Service
public class OrderServiceImpl implements OrderService {

    // MARKET buys have no price limit: reserve the current price plus this headroom. The exchange
    // never fills a MARKET order more than 5% beyond the last trade (MARKET protection), so 10%
    // also covers a last price here that lags the exchange's a little.
    private static final BigDecimal MARKET_BUY_BUFFER = new BigDecimal("1.10");

    // a BUY also reserves the most it could pay in fees (every fill at the taker rate), so a
    // fill can never take the account below zero; the unused part is released as usual
    @org.springframework.beans.factory.annotation.Value("${trading.fees.taker-rate:0.0010}")
    private BigDecimal takerFeeRate = new BigDecimal("0.0010");

    private final OrderRepository orderRepository;
    private final InstrumentClient instrumentClient;
    private final MarketDataClient marketDataClient;
    private final PortfolioClient portfolioClient;
    private final FixClient fixClient;
    private final OrderSettlementService settlement;

    public OrderServiceImpl(OrderRepository orderRepository,
                            InstrumentClient instrumentClient,
                            MarketDataClient marketDataClient,
                            PortfolioClient portfolioClient,
                            FixClient fixClient,
                            OrderSettlementService settlement) {
        this.orderRepository = orderRepository;
        this.instrumentClient = instrumentClient;
        this.marketDataClient = marketDataClient;
        this.portfolioClient = portfolioClient;
        this.fixClient = fixClient;
        this.settlement = settlement;
    }

    @Override
    @Transactional
    public OrderResponse placeOrder(PlaceOrderRequest request) {
        InstrumentResponse instrument = instrumentClient.getInstrument(request.getInstrumentId());
        if (!instrument.isActive()) {
            throw new OrderExecutionException("Instrument not active: " + request.getSymbol());
        }
        OrderType type = request.getOrderType();
        if (type.hasLimitPrice() && (request.getPrice() == null || request.getPrice().signum() <= 0)) {
            throw new OrderExecutionException(type + " orders require a positive price");
        }
        if (type.isStop() && (request.getStopPrice() == null || request.getStopPrice().signum() <= 0)) {
            throw new OrderExecutionException(type + " orders require a positive stop price");
        }
        TimeInForce tif = request.getTimeInForce() == null ? TimeInForce.GTC : request.getTimeInForce();
        if (tif != TimeInForce.GTC && type != OrderType.LIMIT) {
            throw new OrderExecutionException(tif + " applies to LIMIT orders only");
        }

        String symbol = request.getSymbol().toUpperCase();

        // 1. reserve in the portfolio (throws 400 if the user can't afford it)
        String reserveKey = "reserve:" + UUID.randomUUID();
        BigDecimal reservedCash = null;
        if (request.getSide() == OrderSide.BUY) {
            BigDecimal unitPrice = buyReservationPrice(request, symbol);
            reservedCash = unitPrice.multiply(request.getQuantity())
                    .multiply(BigDecimal.ONE.add(takerFeeRate))
                    .setScale(4, RoundingMode.UP);
            BigDecimal amount = reservedCash;
            reserve(() -> portfolioClient.reserveCash(request.getUserId(), reserveKey, new CashRequest(amount)));
        } else {
            reserve(() -> portfolioClient.reserveShares(request.getUserId(), reserveKey,
                    new SharesRequest(symbol, request.getQuantity())));
        }

        // 2. persist; if that fails, give the reservation straight back
        Order saved;
        try {
            saved = orderRepository.save(Order.builder()
                    .userId(request.getUserId())
                    .portfolioId(request.getPortfolioId())
                    .instrumentId(request.getInstrumentId())
                    .symbol(symbol)
                    .side(request.getSide())
                    .orderType(request.getOrderType())
                    .price(type.hasLimitPrice() ? request.getPrice() : null)
                    .stopPrice(type.isStop() ? request.getStopPrice() : null)
                    .timeInForce(tif)
                    .quantity(request.getQuantity())
                    .reservedCash(reservedCash)
                    .status(OrderStatus.EXECUTING)
                    .build());
        } catch (RuntimeException e) {
            settlement.releaseLeftover(Order.builder()
                    .userId(request.getUserId()).symbol(symbol).side(request.getSide())
                    .quantity(request.getQuantity()).reservedCash(reservedCash).build(), "undo:" + reserveKey);
            throw e;
        }

        // 3. send to the exchange only AFTER this transaction commits. The exchange can
        // match and reply within microseconds; if the ExecutionReport arrived before the
        // order row is committed, the fill would be lost.
        UUID orderId = saved.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                if (!fixClient.sendOrder(saved)) {
                    settlement.onRejected(orderId, "Exchange connection unavailable");
                }
            }
        });

        return toResponse(saved);
    }

    @Override
    public OrderResponse getOrder(UUID orderId) {
        return toResponse(findById(orderId));
    }

    @Override
    public Page<OrderResponse> getOrdersByUser(UUID userId, Pageable pageable) {
        return orderRepository.findByUserId(userId, pageable)
                .map(this::toResponse);
    }

    /**
     * Requests cancellation of a working order. The order moves to PENDING_CANCEL and becomes
     * CANCELLED only when the exchange confirms; fills that happen first are still settled.
     */
    @Override
    @Transactional
    public OrderResponse cancelOrder(UUID orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        if (order.getStatus() != OrderStatus.EXECUTING && order.getStatus() != OrderStatus.PARTIALLY_FILLED) {
            throw new OrderExecutionException(
                    "Order cannot be cancelled in status " + order.getStatus());
        }

        order.setStatus(OrderStatus.PENDING_CANCEL);
        Order saved = orderRepository.save(order);

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                if (!fixClient.cancelOrder(saved)) {
                    settlement.onCancelRejected(orderId, "Exchange connection unavailable");
                }
            }
        });

        return toResponse(saved);
    }

    // --- private helpers ---

    /**
     * Per-share cash a BUY sets aside (before the fee buffer): its limit price; for a MARKET
     * order the current price + 10%; for a STOP order, which becomes a MARKET order when it
     * fires, the higher of its stop price and the current price, + 10%.
     */
    private BigDecimal buyReservationPrice(PlaceOrderRequest request, String symbol) {
        return switch (request.getOrderType()) {
            case LIMIT, STOP_LIMIT -> request.getPrice();
            case MARKET -> marketDataClient.getPrice(symbol).getPrice().multiply(MARKET_BUY_BUFFER);
            case STOP -> {
                BigDecimal reference = request.getStopPrice();
                try {
                    reference = reference.max(marketDataClient.getPrice(symbol).getPrice());
                } catch (RuntimeException e) {
                    log.debug("No market price for {} yet; reserving against the stop price", symbol);
                }
                yield reference.multiply(MARKET_BUY_BUFFER);
            }
        };
    }

    private static final Pattern MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"([^\"]*)\"");

    // portfolio-service answers 400 when funds/shares are insufficient — surface its message
    private static void reserve(Runnable call) {
        try {
            call.run();
        } catch (FeignException.BadRequest | FeignException.NotFound e) {
            Matcher m = MESSAGE.matcher(e.contentUTF8());
            throw new InsufficientFundsException(m.find() ? m.group(1) : "Reservation refused by portfolio");
        }
    }

    private Order findById(UUID id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Order not found: " + id
                ));
    }

    private OrderResponse toResponse(Order order) {
        return OrderResponse.builder()
                .id(order.getId())
                .userId(order.getUserId())
                .portfolioId(order.getPortfolioId())
                .instrumentId(order.getInstrumentId())
                .symbol(order.getSymbol())
                .side(order.getSide())
                .orderType(order.getOrderType())
                .quantity(order.getQuantity())
                .price(order.getPrice())
                .stopPrice(order.getStopPrice())
                .timeInForce(order.getTimeInForce())
                .filledQuantity(order.getFilledQuantity())
                .remainingQuantity(order.getRemainingQuantity())
                .executedPrice(order.getExecutedPrice())
                .totalValue(order.getTotalValue())
                .feesPaid(order.getFeesPaid())
                .status(order.getStatus())
                .failureReason(order.getFailureReason())
                .createdAt(order.getCreatedAt())
                .executedAt(order.getExecutedAt())
                .build();
    }
}
