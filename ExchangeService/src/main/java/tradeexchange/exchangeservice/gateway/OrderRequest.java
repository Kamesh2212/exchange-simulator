package tradeexchange.exchangeservice.gateway;

import lombok.Data;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;

import java.math.BigDecimal;

@Data
public class OrderRequest {
    private String orderId;
    private String clientId;
    private String instrumentId;
    private OrderSide side;
    private OrderType type;
    private TimeInForce timeInForce;
    private BigDecimal price;
    private BigDecimal quantity;
    private BigDecimal stopPrice;
    private String cancelRequestId;   // ClOrdID of an OrderCancelRequest (tag 11)
}