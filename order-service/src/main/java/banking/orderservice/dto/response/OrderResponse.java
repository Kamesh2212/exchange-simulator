// response/OrderResponse.java
package banking.orderservice.dto.response;

import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderStatus;
import banking.orderservice.entity.enums.OrderType;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderResponse {
    private UUID id;
    private UUID userId;
    private UUID portfolioId;
    private UUID instrumentId;
    private String symbol;
    private OrderSide side;
    private OrderType orderType;
    private BigDecimal quantity;
    private BigDecimal price;
    private BigDecimal stopPrice;
    private banking.orderservice.entity.enums.TimeInForce timeInForce;
    private BigDecimal filledQuantity;
    private BigDecimal remainingQuantity;
    private BigDecimal executedPrice;
    private BigDecimal totalValue;
    private BigDecimal feesPaid;
    private OrderStatus status;
    private String failureReason;
    private LocalDateTime createdAt;
    private LocalDateTime executedAt;
}