package tradeexchange.simulator.fix;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import quickfix.*;
import quickfix.field.*;
import quickfix.fix44.ExecutionReport;
import quickfix.fix44.NewOrderSingle;
import quickfix.fix44.OrderCancelRequest;
import tradeexchange.simulator.config.SimulatorProperties;
import tradeexchange.simulator.engine.EventInbox;
import tradeexchange.simulator.engine.OrderGateway;
import tradeexchange.simulator.engine.SimEvent;
import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The simulator's FIX session to the exchange (SIMBROKER -> LSE). Sends agents' orders and
 * cancels; turns ExecutionReports into {@link SimEvent}s for the simulation thread.
 */
@Slf4j
@Component
public class SimFixClient implements Application, OrderGateway, SmartLifecycle {

    private final SimulatorProperties props;
    private final EventInbox inbox;
    private final AtomicLong cancelSeq = new AtomicLong();
    private volatile SessionID sessionId;
    private Initiator initiator;

    public SimFixClient(SimulatorProperties props, EventInbox inbox) {
        this.props = props;
        this.inbox = inbox;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void start() {
        try {
            // same format as the other services' .cfg files; host/port/ids come from config
            String cfg = String.join("\n",
                    "[DEFAULT]",
                    "ConnectionType=initiator",
                    "SocketConnectHost=" + props.fix().host(),
                    "SocketConnectPort=" + props.fix().port(),
                    "HeartBtInt=30",
                    "ReconnectInterval=5",
                    "StartTime=00:00:00",
                    "EndTime=00:00:00",
                    "ResetOnLogon=Y",
                    "ResetOnLogout=Y",
                    "ResetOnDisconnect=Y",
                    "ScreenLogShowIncoming=N",
                    "ScreenLogShowOutgoing=N",
                    "",
                    "[SESSION]",
                    "BeginString=FIX.4.4",
                    "SenderCompID=" + props.fix().senderCompId(),
                    "TargetCompID=" + props.fix().targetCompId(),
                    "");
            SessionSettings settings = new SessionSettings(
                    new java.io.ByteArrayInputStream(cfg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

            initiator = new SocketInitiator(this, new MemoryStoreFactory(), settings,
                    new ScreenLogFactory(settings), new DefaultMessageFactory());
            initiator.start();
            log.info("FIX initiator started -> {}:{}", props.fix().host(), props.fix().port());
        } catch (ConfigError e) {
            throw new IllegalStateException("Invalid FIX configuration", e);
        }
    }

    @Override
    @PreDestroy
    public void stop() {
        if (initiator != null) {
            initiator.stop();
            initiator = null;
        }
    }

    @Override
    public boolean isRunning() {
        return initiator != null;
    }

    // ------------------------------------------------------------------ OrderGateway

    @Override
    public boolean isConnected() {
        SessionID id = sessionId;
        return id != null && Session.lookupSession(id) != null && Session.lookupSession(id).isLoggedOn();
    }

    @Override
    public boolean newOrder(String orderId, String account, String symbol, Side side, Kind kind,
                            BigDecimal price, BigDecimal quantity) {
        if (!isConnected()) return false;
        char ordType = kind == Kind.MARKET ? OrdType.MARKET : OrdType.LIMIT;
        NewOrderSingle msg = new NewOrderSingle(new ClOrdID(orderId), fixSide(side),
                new TransactTime(), new OrdType(ordType));
        msg.set(new Symbol(symbol));
        msg.set(new OrderQty(quantity.doubleValue()));
        msg.set(new Account(account));
        if (kind != Kind.MARKET) msg.set(new Price(price.doubleValue()));
        msg.set(new TimeInForce(kind == Kind.IOC ? TimeInForce.IMMEDIATE_OR_CANCEL : TimeInForce.GOOD_TILL_CANCEL));
        return send(msg);
    }

    @Override
    public boolean cancel(String orderId, String symbol, Side side, BigDecimal quantity) {
        if (!isConnected()) return false;
        OrderCancelRequest msg = new OrderCancelRequest(new OrigClOrdID(orderId),
                new ClOrdID(orderId + "-c" + cancelSeq.incrementAndGet()), fixSide(side), new TransactTime());
        msg.set(new Symbol(symbol));
        msg.set(new OrderQty(quantity.doubleValue()));
        return send(msg);
    }

    private boolean send(Message msg) {
        try {
            return Session.sendToTarget(msg, sessionId);
        } catch (SessionNotFound e) {
            return false;
        }
    }

    private static quickfix.field.Side fixSide(Side side) {
        return new quickfix.field.Side(side == Side.BUY ? quickfix.field.Side.BUY : quickfix.field.Side.SELL);
    }

    // ------------------------------------------------------------------ inbound

    @Override
    public void fromApp(Message message, SessionID sessionId) {
        if (message instanceof quickfix.fix44.OrderCancelReject reject) {
            // "too late to cancel": the order is no longer in the book (it filled or was cancelled)
            try {
                inbox.post(new SimEvent.OrderDone(reject.getString(OrigClOrdID.FIELD), false, "cancel rejected"));
            } catch (FieldNotFound ignored) { }
            return;
        }
        if (!(message instanceof ExecutionReport report)) return;
        try {
            String id = report.isSetField(OrigClOrdID.FIELD)
                    ? report.getString(OrigClOrdID.FIELD)
                    : report.getString(ClOrdID.FIELD);
            char execType = report.getChar(ExecType.FIELD);
            switch (execType) {
                case ExecType.PARTIAL_FILL, ExecType.FILL, ExecType.TRADE -> inbox.post(new SimEvent.Fill(id,
                        report.getDouble(LastQty.FIELD), report.getDouble(LastPx.FIELD),
                        report.getDouble(LeavesQty.FIELD),
                        report.isSetField(Commission.FIELD) ? report.getDouble(Commission.FIELD) : 0));
                case ExecType.CANCELED, ExecType.EXPIRED -> inbox.post(new SimEvent.OrderDone(id, false, null));
                case ExecType.REJECTED -> inbox.post(new SimEvent.OrderDone(id, true,
                        report.isSetField(Text.FIELD) ? report.getString(Text.FIELD) : null));
                default -> { }
            }
        } catch (FieldNotFound e) {
            log.warn("Malformed ExecutionReport: {}", e.getMessage());
        }
    }

    @Override
    public void onLogon(SessionID sessionId) {
        this.sessionId = sessionId;
        inbox.post(new SimEvent.SessionReset());
        log.info("FIX session logged on: {}", sessionId);
    }

    @Override
    public void onLogout(SessionID sessionId) {
        log.warn("FIX session logged out: {}", sessionId);
    }

    @Override public void onCreate(SessionID sessionId) { this.sessionId = sessionId; }
    @Override public void toAdmin(Message message, SessionID sessionId) { }
    @Override public void fromAdmin(Message message, SessionID sessionId) { }
    @Override public void toApp(Message message, SessionID sessionId) { }
}
