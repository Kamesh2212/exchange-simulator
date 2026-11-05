package tradeexchange.exchangeservice.domain;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderStatus;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Order {

    private String orderId;
    private String clientId;
    private String instrumentId;
    private OrderSide side;
    private OrderType type;
    private TimeInForce timeInForce;

    private BigDecimal price;         // null for MARKET orders
    private BigDecimal stopPrice;     // null unless STOP or STOP_LIMIT
    private BigDecimal quantity;      // original requested quantity
    private BigDecimal remainingQty;  // decreases with each fill

    private OrderStatus status;
    private long sequenceNumber;      // assigned by SequenceNumberGenerator
    private long receivedAt;          // nanoseconds — ExchangeClock
    private long expiresAt;           // nanoseconds — for GTD orders, else 0

    // standard getters/setters or use Lombok @Data
}