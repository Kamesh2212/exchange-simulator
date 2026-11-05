package tradeexchange.exchangeservice.pipeline;

import quickfix.SessionID;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;
import tradeexchange.exchangeservice.domain.Enum.EventType;

import java.math.BigDecimal;

public class OrderEvent {

    // These fields are reused — the ring buffer pre-allocates these objects at startup
    public String orderId;
    public String clientId;
    public String instrumentId;
    public OrderSide side;
    public OrderType type;
    public TimeInForce timeInForce;
    public BigDecimal price;
    public BigDecimal quantity;
    public BigDecimal stopPrice;
    public EventType eventType;
    public SessionID sessionId;
    public long timestamp;
    public String cancelRequestId;

    public void clear() {
        orderId = null;
        clientId = null;
        instrumentId = null;
        side = null;
        type = null;
        price = null;
        quantity = null;
        stopPrice = null;
        eventType = null;
        sessionId = null;
        timestamp = 0;
        timeInForce = null;      // was never cleared: a stale TIF could leak into the next event
        cancelRequestId = null;
    }
}