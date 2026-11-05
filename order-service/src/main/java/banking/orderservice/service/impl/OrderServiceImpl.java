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
import banking.orderservice.exception.InsufficientFundsException;
import banking.orderservice.exception.OrderExecutionException;
import banking.orderservice.exception.ResourceNotFoundException;
import banking.orderservice.fix.FixClient;
import banking.orderservice.repository.OrderRepository;
import banking.orderservice.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final InstrumentClient instrumentClient;
    private final MarketDataClient marketDataClient;
    private final PortfolioClient portfolioClient;
    private final FixClient fixClient;


    @Lazy
    @Autowired
    private OrderService self;

    public OrderServiceImpl(OrderRepository orderRepository,
                            InstrumentClient instrumentClient,
                            MarketDataClient marketDataClient,
                            PortfolioClient portfolioClient,
                            FixClient fixClient) {
        this.orderRepository = orderRepository;
        this.instrumentClient = instrumentClient;
        this.marketDataClient = marketDataClient;
        this.portfolioClient = portfolioClient;
        this.fixClient = fixClient;
    }


    @Override
    @Transactional
    public OrderResponse placeOrder(PlaceOrderRequest request) {
        InstrumentResponse instrument = instrumentClient.getInstrument(request.getInstrumentId());
        if (!instrument.isActive()) {
            throw new OrderExecutionException("Instrument not active: " + request.getSymbol());
        }

        PriceResponse price = marketDataClient.getPrice(request.getSymbol().toUpperCase());

        // Use the requested price if it's a LIMIT order, otherwise use market price for estimation
        BigDecimal referencePrice = (request.getOrderType() == OrderType.LIMIT)
                ? request.getPrice()
                : price.getPrice();

        BigDecimal estimatedValue = referencePrice.multiply(request.getQuantity());

        if (request.getSide() == OrderSide.BUY) {
            PortfolioResponse portfolio = portfolioClient.getPortfolio(request.getUserId());
            if (portfolio.getCashBalance().compareTo(estimatedValue) < 0) {
                throw new InsufficientFundsException("Insufficient cash for order");
            }
        }

        Order order = Order.builder()
                .userId(request.getUserId())
                .portfolioId(request.getPortfolioId())
                .instrumentId(request.getInstrumentId())
                .symbol(request.getSymbol().toUpperCase())
                .side(request.getSide())
                .orderType(request.getOrderType()) // Use value from request
                .price(request.getPrice())         // Save the limit price
                .quantity(request.getQuantity())
                .status(OrderStatus.EXECUTING)
                .build();

        Order saved = orderRepository.save(order);

        // Send to the exchange only AFTER this transaction commits. The exchange can
        // match and reply within microseconds; if the ExecutionReport arrives before
        // the order row is committed, FixExecutionReportHandler can't find it and the
        // fill is lost (order stuck in EXECUTING, portfolio never updated).
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                if (!fixClient.sendOrder(saved)) {
                    saved.setStatus(OrderStatus.FAILED);
                    saved.setFailureReason("Exchange connection unavailable");
                    orderRepository.save(saved);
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

    @Override
    @Transactional
    public OrderResponse cancelOrder(UUID orderId) {
        Order order = findById(orderId);

        if (order.getStatus() != OrderStatus.PENDING) {
            throw new OrderExecutionException(
                    "Only PENDING orders can be cancelled. Current status: " + order.getStatus()
            );
        }

        order.setStatus(OrderStatus.CANCELLED);
        return toResponse(orderRepository.save(order));
    }

    // --- private helpers ---

    private void executeBuy(Order order, BigDecimal executedPrice, BigDecimal totalValue) {
        // check cash balance
        PortfolioResponse portfolio = portfolioClient.getPortfolio(order.getUserId());

        if (portfolio.getCashBalance().compareTo(totalValue) < 0) {
            throw new InsufficientFundsException(
                    "Insufficient cash. Required: " + totalValue +
                            ", Available: " + portfolio.getCashBalance()
            );
        }

        // deduct cash
        portfolioClient.withdrawCash(order.getUserId(), new CashRequest(totalValue));

        // add position
        portfolioClient.updatePosition(order.getUserId(), new UpdatePositionRequest(
                order.getInstrumentId(),
                order.getSymbol(),
                order.getQuantity(),
                executedPrice
        ));
    }

    private void executeSell(Order order, BigDecimal executedPrice, BigDecimal totalValue) {

        // 1. check position exists
        PortfolioResponse portfolio = portfolioClient.getPortfolio(order.getUserId());

        PositionResponse position = portfolio.getPositions().stream()
                .filter(p -> p.getSymbol().equals(order.getSymbol()))
                .findFirst()
                .orElseThrow(() -> new OrderExecutionException(
                        "No position found for symbol: " + order.getSymbol()
                ));

        // 2. check sufficient quantity
        if (position.getQuantity().compareTo(order.getQuantity()) < 0) {
            throw new InsufficientFundsException(
                    "Insufficient quantity. Trying to sell: " + order.getQuantity() +
                            ", Available: " + position.getQuantity()
            );
        }

        // 3. now safe to execute
        portfolioClient.depositCash(order.getUserId(), new CashRequest(totalValue));

        portfolioClient.updatePosition(order.getUserId(), new UpdatePositionRequest(
                order.getInstrumentId(),
                order.getSymbol(),
                order.getQuantity().negate(),
                executedPrice
        ));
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
                .executedPrice(order.getExecutedPrice())
                .totalValue(order.getTotalValue())
                .status(order.getStatus())
                .failureReason(order.getFailureReason())
                .createdAt(order.getCreatedAt())
                .executedAt(order.getExecutedAt())
                .build();
    }
}