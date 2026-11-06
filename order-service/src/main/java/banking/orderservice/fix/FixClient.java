package banking.orderservice.fix;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import quickfix.*;
import quickfix.field.*;
import quickfix.fix44.NewOrderSingle;
import quickfix.fix44.OrderCancelRequest;
import banking.orderservice.entity.Order;
import banking.orderservice.entity.enums.OrderSide;

import java.math.BigDecimal;

@Slf4j
@Component
@RequiredArgsConstructor
public class FixClient implements Application {

    @Value("${fix.session.sender-comp-id:JPMC}")
    private String senderCompId;

    @Value("${fix.session.target-comp-id:LSE}")
    private String targetCompId;

    private final FixExecutionReportHandler executionReportHandler;
    private final banking.orderservice.service.OrderSettlementService settlement;

    private SessionID sessionId;


    /** @return true if the order was handed to the FIX session */
    public boolean sendOrder(Order order) {
        if (sessionId == null) {
            log.error("FIX session not established — cannot send order {}", order.getId());
            return false;
        }
        try {
            char fixOrdType = switch (order.getOrderType()) {
                case MARKET -> OrdType.MARKET;
                case LIMIT -> OrdType.LIMIT;
                case STOP -> OrdType.STOP_STOP_LOSS;
                case STOP_LIMIT -> OrdType.STOP_LIMIT;
            };

            NewOrderSingle msg = new NewOrderSingle(
                    new ClOrdID(order.getId().toString()),
                    new Side(order.getSide() == OrderSide.BUY ? Side.BUY : Side.SELL),
                    new TransactTime(),
                    new OrdType(fixOrdType) // Use the dynamic type
            );

            msg.set(new Symbol(order.getSymbol()));
            msg.set(new OrderQty(order.getQuantity().doubleValue()));
            msg.set(new Account(order.getUserId().toString()));

            // LIMIT and STOP_LIMIT carry their price (tag 44); stops their trigger (StopPx, tag 99)
            if (order.getOrderType().hasLimitPrice() && order.getPrice() != null) {
                msg.set(new Price(order.getPrice().doubleValue()));
            }
            if (order.getOrderType().isStop() && order.getStopPrice() != null) {
                msg.set(new StopPx(order.getStopPrice().doubleValue()));
            }
            msg.set(new TimeInForce(switch (order.getTimeInForce() == null
                    ? banking.orderservice.entity.enums.TimeInForce.GTC : order.getTimeInForce()) {
                case GTC -> TimeInForce.GOOD_TILL_CANCEL;
                case IOC -> TimeInForce.IMMEDIATE_OR_CANCEL;
                case FOK -> TimeInForce.FILL_OR_KILL;
            }));

            Session.sendToTarget(msg, sessionId);
            log.info("Sent FIX {} order {} for {} {}",
                    order.getOrderType(), order.getId(), order.getSide(), order.getSymbol());
            return true;
        } catch (SessionNotFound e) {
            log.error("FIX session not found: {}", e.getMessage());
            return false;
        }
    }


    /** @return true if the cancel request was handed to the FIX session */
    public boolean cancelOrder(Order order) {
        if (sessionId == null) {
            log.error("FIX session not established — cannot cancel order {}", order.getId());
            return false;
        }
        try {
            OrderCancelRequest msg = new OrderCancelRequest(
                new OrigClOrdID(order.getId().toString()),
                // unique per request so a second cancel attempt is distinguishable
                new ClOrdID(order.getId() + "-cancel-" + System.currentTimeMillis()),
                new Side(order.getSide() == OrderSide.BUY ? Side.BUY : Side.SELL),
                new TransactTime()
            );
            msg.set(new Symbol(order.getSymbol()));
            msg.set(new OrderQty(order.getQuantity().doubleValue()));
            Session.sendToTarget(msg, sessionId);
            log.info("Sent FIX cancel for order {}", order.getId());
            return true;
        } catch (SessionNotFound e) {
            log.error("FIX session not found for cancel: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void fromApp(Message message, SessionID sessionId)
            throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, UnsupportedMessageType {
        executionReportHandler.handle(message, sessionId);  // actually call it
    }

    @Override public void onLogon(SessionID sessionId) {
        java.time.LocalDateTime connectedAt = java.time.LocalDateTime.now();
        this.sessionId = sessionId;
        log.info("FIX session established with LSE: {}", sessionId);
        // the exchange cancels our resting orders when the session drops (and has none after a
        // restart): settle that here, off the FIX thread. Orders placed from now on are kept.
        Thread t = new Thread(() -> reconcile(connectedAt), "fix-reconcile");
        t.setDaemon(true);
        t.start();
    }

    private void reconcile(java.time.LocalDateTime connectedAt) {
        try {
            for (Order stale : settlement.cancelOrdersFromBefore(connectedAt)) {
                cancelOrder(stale);   // in case one did survive at the exchange: then it really is cancelled
            }
        } catch (Exception e) {
            log.error("Reconciling orders after reconnect failed: {}", e.getMessage(), e);
        }
    }

    @Override public void onLogout(SessionID sessionId) {
        this.sessionId = null;
        log.warn("FIX session lost with LSE: {}", sessionId);
    }

    @Override public void onCreate(SessionID sessionId) { }
    @Override public void toAdmin(Message message, SessionID sessionId) { }
    @Override public void fromAdmin(Message message, SessionID sessionId)
            throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, RejectLogon { }
    @Override
    public void toApp(Message message, SessionID sessionId) throws DoNotSend {
        System.out.println("=== FIX OUTBOUND ===");
        System.out.println("From : " + sessionId.getSenderCompID());
        System.out.println("To   : " + sessionId.getTargetCompID());
        System.out.println("Host : " + sessionId.getSessionQualifier());
        System.out.println("Raw  : " + message.toString().replace('\u0001', '|'));
        System.out.println("====================");
    }
}