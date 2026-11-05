package tradeexchange.exchangeservice.fix.gateway;

import org.springframework.stereotype.Component;
import quickfix.*;
import quickfix.field.*;
import quickfix.fix44.NewOrderSingle;
import quickfix.fix44.OrderCancelRequest;
import tradeexchange.exchangeservice.pipeline.OrderEventProducer;
import tradeexchange.exchangeservice.gateway.OrderRequest;
import tradeexchange.exchangeservice.domain.Enum.EventType;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;

import java.math.BigDecimal;

@Component
public class FixOrderGateway implements Application {

    private final OrderEventProducer producer;
    private final OrderValidator validator;

    public FixOrderGateway(OrderEventProducer producer, OrderValidator validator) {
        this.producer = producer;
        this.validator = validator;
    }

    @Override
    public void fromApp(Message message, SessionID sessionId)
            throws FieldNotFound, IncorrectDataFormat,
            IncorrectTagValue, UnsupportedMessageType {

        if (message instanceof NewOrderSingle order) {
            OrderRequest request = mapToOrderRequest(order, sessionId);

            ValidationResult result = validator.validate(request);
            if (!result.isValid()) {
                sendReject(sessionId, request.getOrderId(), result.getReason());
                return;
            }

            producer.publish(request, EventType.NEW_ORDER, sessionId);
        }

        if (message instanceof OrderCancelRequest cancel) {
            OrderRequest request = mapCancelRequest(cancel, sessionId);
            producer.publish(request, EventType.CANCEL_ORDER, sessionId);
        }
    }

    private OrderRequest mapToOrderRequest(NewOrderSingle msg, SessionID sessionId)
            throws FieldNotFound {

        OrderRequest request = new OrderRequest();

        request.setOrderId(msg.getString(ClOrdID.FIELD));
        request.setInstrumentId(msg.getString(Symbol.FIELD));

        char side = msg.getChar(Side.FIELD);
        request.setSide(side == Side.BUY ? OrderSide.BUY : OrderSide.SELL);

        char type = msg.getChar(OrdType.FIELD);
        request.setType(mapOrderType(type));

        if (msg.isSetField(Price.FIELD)) {
            request.setPrice(BigDecimal.valueOf(msg.getDouble(Price.FIELD)));
        }

        request.setQuantity(BigDecimal.valueOf(msg.getDouble(OrderQty.FIELD)));

        if (msg.isSetField(quickfix.field.TimeInForce.FIELD)) {
            char tif = msg.getChar(quickfix.field.TimeInForce.FIELD);
            request.setTimeInForce(mapTimeInForce(tif));
        }

        if (msg.isSetField(Account.FIELD)) {
            request.setClientId(msg.getString(Account.FIELD));
        } else {
            request.setClientId(sessionId.getTargetCompID());
        }

        return request;
    }

    private OrderRequest mapCancelRequest(OrderCancelRequest msg, SessionID sessionId)
            throws FieldNotFound {

        OrderRequest request = new OrderRequest();
        request.setOrderId(msg.getString(OrigClOrdID.FIELD));
        request.setClientId(sessionId.getTargetCompID());
        request.setInstrumentId(msg.getString(Symbol.FIELD));

        char side = msg.getChar(Side.FIELD);
        request.setSide(side == Side.BUY ? OrderSide.BUY : OrderSide.SELL);

        return request;
    }

    private OrderType mapOrderType(char type) {
        return switch (type) {
            case OrdType.MARKET -> OrderType.MARKET;
            case OrdType.LIMIT  -> OrderType.LIMIT;
            default             -> OrderType.LIMIT;
        };
    }

    private TimeInForce mapTimeInForce(char tif) {
        return switch (tif) {
            case quickfix.field.TimeInForce.GOOD_TILL_CANCEL    -> TimeInForce.GTC;
            case quickfix.field.TimeInForce.DAY                 -> TimeInForce.DAY;
            case quickfix.field.TimeInForce.IMMEDIATE_OR_CANCEL -> TimeInForce.IOC;
            case quickfix.field.TimeInForce.FILL_OR_KILL        -> TimeInForce.FOK;
            default                                             -> TimeInForce.DAY;
        };
    }

    private void sendReject(SessionID sessionId, String orderId, String reason) {
        // TODO — implement FIX reject ExecutionReport in publisher layer
    }

    @Override public void onCreate(SessionID sessionId) {
        System.out.println("FIX session created: " + sessionId);
    }

    @Override public void onLogon(SessionID sessionId) {
        System.out.println("Broker connected: " + sessionId.getTargetCompID());
    }

    @Override public void onLogout(SessionID sessionId) {
        System.out.println("Broker disconnected: " + sessionId.getTargetCompID());
    }

    @Override public void toAdmin(Message message, SessionID sessionId) { }

    @Override public void fromAdmin(Message message, SessionID sessionId)
            throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, RejectLogon { }

    @Override public void toApp(Message message, SessionID sessionId) throws DoNotSend { }
}