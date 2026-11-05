package banking.orderservice.fix;

import banking.orderservice.client.PortfolioClient;
import banking.orderservice.dto.external.CashRequest;
import banking.orderservice.dto.external.UpdatePositionRequest;
import banking.orderservice.entity.Order;
import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderStatus;
import banking.orderservice.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import quickfix.*;
import quickfix.field.*;
import quickfix.fix44.ExecutionReport;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class FixExecutionReportHandler {

    private final OrderRepository orderRepository;
    private final PortfolioClient portfolioClient;

    public void handle(Message message, SessionID sessionId) {
        if (!(message instanceof ExecutionReport report)) return;

        try {
            String clOrdId = report.getString(ClOrdID.FIELD);
            char ordStatus = report.getChar(OrdStatus.FIELD);

            var found = orderRepository.findById(UUID.fromString(clOrdId));
            if (found.isEmpty()) {
                log.warn("ExecutionReport for unknown order {} (status {}) — dropped", clOrdId, ordStatus);
                return;
            }
            found.ifPresent(order -> {
                try {
                    processReport(order, ordStatus, report);
                } catch (FieldNotFound e) {
                    log.error("Missing field in ExecutionReport for order {}: {}", clOrdId, e.getMessage());
                    order.setStatus(OrderStatus.FAILED);
                    order.setFailureReason("Malformed ExecutionReport: " + e.getMessage());
                    orderRepository.save(order);
                }
            });

        } catch (FieldNotFound e) {
            log.error("Missing required field in ExecutionReport: {}", e.getMessage());
        }
    }

    private void processReport(Order order, char ordStatus, ExecutionReport report)
            throws FieldNotFound {

        switch (ordStatus) {
            case OrdStatus.FILLED -> {
                BigDecimal executedPrice = BigDecimal.valueOf(report.getDouble(AvgPx.FIELD));
                BigDecimal totalValue = executedPrice.multiply(order.getQuantity());

                order.setStatus(OrderStatus.FILLED);
                order.setExecutedPrice(executedPrice);
                order.setTotalValue(totalValue);
                order.setExecutedAt(LocalDateTime.now());
                orderRepository.save(order);

                updatePortfolio(order, executedPrice, totalValue);

                log.info("Order {} FILLED at {}", order.getId(), executedPrice);
            }
            case OrdStatus.PARTIALLY_FILLED -> {
                order.setStatus(OrderStatus.PARTIALLY_FILLED);
                orderRepository.save(order);
                log.info("Order {} PARTIALLY FILLED", order.getId());
            }
            case OrdStatus.REJECTED -> {
                String reason = report.isSetField(Text.FIELD)
                        ? report.getString(Text.FIELD)
                        : "Rejected by exchange";
                order.setStatus(OrderStatus.FAILED);
                order.setFailureReason(reason);
                orderRepository.save(order);
                log.warn("Order {} REJECTED: {}", order.getId(), reason);
            }
            case OrdStatus.CANCELED -> {
                order.setStatus(OrderStatus.CANCELLED);
                orderRepository.save(order);
                log.info("Order {} CANCELLED", order.getId());
            }
        }
    }

    private void updatePortfolio(Order order, BigDecimal executedPrice, BigDecimal totalValue) {
        try {
            if (order.getSide() == OrderSide.BUY) {
                portfolioClient.withdrawCash(order.getUserId(), new CashRequest(totalValue));
                portfolioClient.updatePosition(order.getUserId(), new UpdatePositionRequest(
                        order.getInstrumentId(),
                        order.getSymbol(),
                        order.getQuantity(),
                        executedPrice
                ));
            } else {
                portfolioClient.depositCash(order.getUserId(), new CashRequest(totalValue));
                portfolioClient.updatePosition(order.getUserId(), new UpdatePositionRequest(
                        order.getInstrumentId(),
                        order.getSymbol(),
                        order.getQuantity().negate(),
                        executedPrice
                ));
            }
        } catch (Exception e) {
            log.error("Portfolio update failed for order {}: {}", order.getId(), e.getMessage());
            // order is already FILLED — portfolio failure is logged but doesn't revert the fill
        }
    }
}