package tradeexchange.exchangeservice.fix.publisher;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import quickfix.*;
import quickfix.field.*;
import quickfix.fix44.ExecutionReport;
import quickfix.fix44.OrderCancelReject;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.gateway.OrderRequest;
import tradeexchange.exchangeservice.matching.AuctionResult;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.orderbook.OrderBookEntry;

import java.util.List;
import java.util.UUID;

/**
 * Turns engine outcomes into FIX 4.4 messages for the broker:
 * acks, fills (taker + maker), rejects, cancel confirmations and cancel rejects.
 */
@Slf4j
@Component
public class OrderStatusPublisher {

    /**
     * Sends ExecutionReports for one processed order. The incoming order's reports go to
     * {@code sessionId}; each resting (maker) order's fill goes to the session that placed
     * it, looked up via {@code sessionOf} — the counterparty may be a different broker.
     */
    public void publish(MatchResult result, SessionID sessionId,
                        java.util.function.Function<String, SessionID> sessionOf) {
        try {
            switch (result.getFinalStatus()) {
                case ACCEPTED     -> sendAck(result, sessionId);
                case FILLED       -> sendFills(result, sessionId, sessionOf);
                case PARTIAL_FILL -> {
                    sendFills(result, sessionId, sessionOf);
                    if (result.isRemainderCancelled()) {
                        sendRemainderCancelled(result, sessionId);
                    }
                }
                case REJECTED     -> sendReject(result, sessionId);
                default           -> { }
            }
        } catch (SessionNotFound e) {
            // broker disconnected between order arriving and report going out
            log.error("Session not found when publishing result: {}", e.getMessage());
        }
    }

    /** An auction's trades: both sides were resting orders, each reported to its own broker. */
    public void publishAuctionFills(AuctionResult auction,
                                    java.util.function.Function<String, SessionID> sessionOf) {
        for (Trade trade : auction.getTradesOrEmpty()) {
            for (Trade.FillState fill : List.of(trade.getTaker(), trade.getMaker())) {
                SessionID session = sessionOf.apply(fill.orderId());
                if (session == null) {
                    log.warn("No session known for order {} — auction fill report not sent", fill.orderId());
                    continue;
                }
                try {
                    sendFill(trade, fill, session);
                } catch (SessionNotFound e) {
                    log.error("Session {} unavailable for auction fill of {}: {}", session, fill.orderId(), e.getMessage());
                }
            }
        }
    }

    // order resting in book — no fill yet
    private void sendAck(MatchResult result, SessionID sessionId)
            throws SessionNotFound {

        ExecutionReport report = new ExecutionReport(
            new OrderID(result.getOrder().getOrderId()),
            new ExecID(UUID.randomUUID().toString()),
            new ExecType(ExecType.NEW),
            new OrdStatus(OrdStatus.NEW),
            side(result.getOrder().getSide()),
            new LeavesQty(result.getOrder().getRemainingQty().doubleValue()),
            new CumQty(0),
            new AvgPx(0)
        );

        report.set(new Symbol(result.getOrder().getInstrumentId()));
        report.set(new ClOrdID(result.getOrder().getOrderId()));

        Session.sendToTarget(report, sessionId);
    }

    // two ExecutionReports per trade: one for the aggressor (taker) and one for the
    // resting order (maker), each with that order's own CumQty / LeavesQty / AvgPx.
    private void sendFills(MatchResult result, SessionID takerSession,
                           java.util.function.Function<String, SessionID> sessionOf)
            throws SessionNotFound {

        for (Trade trade : result.getTrades()) {
            sendFill(trade, trade.getTaker(), takerSession);

            SessionID makerSession = sessionOf.apply(trade.getMakerOrderId());
            if (makerSession == null) {
                log.warn("No session known for maker order {} — fill report not sent", trade.getMakerOrderId());
                continue;
            }
            try {
                sendFill(trade, trade.getMaker(), makerSession);
            } catch (SessionNotFound e) {
                // maker's broker is disconnected; don't let it stop the taker's reports
                log.error("Maker session {} unavailable for order {}: {}",
                        makerSession, trade.getMakerOrderId(), e.getMessage());
            }
        }
    }

    private void sendFill(Trade trade, Trade.FillState fill, SessionID sessionId)
            throws SessionNotFound {

        boolean fullyFilled = fill.isFullyFilled();
        char ordStatus = fullyFilled ? OrdStatus.FILLED : OrdStatus.PARTIALLY_FILLED;
        char execType  = fullyFilled ? ExecType.FILL : ExecType.PARTIAL_FILL;

        ExecutionReport report = new ExecutionReport(
            new OrderID(fill.orderId()),
            new ExecID(trade.getTradeId() + (fill == trade.getMaker() ? "-M" : "-T")),
            new ExecType(execType),
            new OrdStatus(ordStatus),
            side(fill.side()),
            new LeavesQty(fill.leavesQty().doubleValue()),
            new CumQty(fill.cumQty().doubleValue()),
            new AvgPx(fill.avgPx().doubleValue())
        );

        report.set(new Symbol(trade.getInstrumentId()));
        report.set(new ClOrdID(fill.orderId()));
        report.set(new LastPx(trade.getExecutionPrice().doubleValue()));
        report.set(new LastQty(trade.getQuantity().doubleValue()));
        // this order's fee for this fill, as an absolute amount (FIX tags 12 / 13)
        report.set(new Commission(fill.fee().doubleValue()));
        report.set(new CommType(CommType.ABSOLUTE));

        Session.sendToTarget(report, sessionId);
    }

    // IOC / MARKET: part filled, the rest is cancelled rather than resting in the book
    private void sendRemainderCancelled(MatchResult result, SessionID sessionId)
            throws SessionNotFound {

        List<Trade> trades = result.getTrades();
        Trade.FillState taker = trades.get(trades.size() - 1).getTaker();

        ExecutionReport report = new ExecutionReport(
            new OrderID(taker.orderId()),
            new ExecID(UUID.randomUUID().toString()),
            new ExecType(ExecType.CANCELED),
            new OrdStatus(OrdStatus.CANCELED),
            side(taker.side()),
            new LeavesQty(0),
            new CumQty(taker.cumQty().doubleValue()),
            new AvgPx(taker.avgPx().doubleValue())
        );
        report.set(new Symbol(result.getOrder().getInstrumentId()));
        report.set(new ClOrdID(taker.orderId()));
        report.set(text("Unfilled remainder cancelled (" + result.getOrder().getType() + ")"));

        Session.sendToTarget(report, sessionId);
    }

    // order rejected by the engine — FOK failed, no liquidity, etc
    private void sendReject(MatchResult result, SessionID sessionId)
            throws SessionNotFound {
        sendRejectReport(result.getOrder().getOrderId(), result.getOrder().getSide(),
                result.getOrder().getInstrumentId(), result.getRejectReason(), sessionId);
    }

    /** Order failed validation in the gateway and never reached the engine. */
    public void rejectBeforeMatching(OrderRequest request, String reason, SessionID sessionId) {
        try {
            sendRejectReport(request.getOrderId(), request.getSide(),
                    request.getInstrumentId(), reason, sessionId);
        } catch (SessionNotFound e) {
            log.error("Session not found when rejecting order {}: {}", request.getOrderId(), e.getMessage());
        }
    }

    private void sendRejectReport(String orderId, OrderSide orderSide, String instrumentId,
                                  String reason, SessionID sessionId) throws SessionNotFound {
        ExecutionReport report = new ExecutionReport(
            new OrderID(orderId),
            new ExecID(UUID.randomUUID().toString()),
            new ExecType(ExecType.REJECTED),
            new OrdStatus(OrdStatus.REJECTED),
            side(orderSide),
            new LeavesQty(0),
            new CumQty(0),
            new AvgPx(0)
        );

        if (instrumentId != null) report.set(new Symbol(instrumentId));
        report.set(new ClOrdID(orderId));
        report.set(text(reason != null ? reason : "Rejected"));

        Session.sendToTarget(report, sessionId);
    }

    /** Resting order removed from the book at the broker's request. */
    public void publishCancelled(OrderBookEntry cancelled, String instrumentId,
                                 String cancelRequestId, SessionID sessionId) {
        try {
            ExecutionReport report = new ExecutionReport(
                new OrderID(cancelled.orderId),
                new ExecID(UUID.randomUUID().toString()),
                new ExecType(ExecType.CANCELED),
                new OrdStatus(OrdStatus.CANCELED),
                side(cancelled.side),
                new LeavesQty(0),
                new CumQty(cancelled.getCumQty().doubleValue()),
                new AvgPx(cancelled.getAvgPx().doubleValue())
            );
            report.set(new Symbol(instrumentId));
            report.set(new ClOrdID(cancelRequestId != null ? cancelRequestId : cancelled.orderId));
            report.set(new OrigClOrdID(cancelled.orderId));
            Session.sendToTarget(report, sessionId);
        } catch (SessionNotFound e) {
            log.error("Session not found when confirming cancel of {}: {}", cancelled.orderId, e.getMessage());
        }
    }

    /** Cancel could not be applied — the order is no longer working. */
    public void publishCancelReject(String orderId, String cancelRequestId, String reason,
                                    SessionID sessionId) {
        try {
            OrderCancelReject reject = new OrderCancelReject(
                new OrderID(orderId),
                new ClOrdID(cancelRequestId != null ? cancelRequestId : orderId),
                new OrigClOrdID(orderId),
                new OrdStatus(OrdStatus.REJECTED),
                new CxlRejResponseTo(CxlRejResponseTo.ORDER_CANCEL_REQUEST)
            );
            reject.set(new CxlRejReason(CxlRejReason.TOO_LATE_TO_CANCEL));
            reject.set(text(reason));
            Session.sendToTarget(reject, sessionId);
        } catch (SessionNotFound e) {
            log.error("Session not found when rejecting cancel of {}: {}", orderId, e.getMessage());
        }
    }

    /**
     * FIX Text (tag 58) as plain ASCII. A non-ASCII character (e.g. a dash) is counted as one
     * character but sent as several bytes, so the receiver's checksum fails and it drops the whole
     * message: the order would never learn it was rejected.
     */
    static Text text(String s) {
        String ascii = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFKD)
                .replace('—', '-').replace('–', '-')   // em / en dash
                .replaceAll("[^\\x20-\\x7E]", "");
        return new Text(ascii);
    }

    private static Side side(OrderSide s) {
        return new Side(s == OrderSide.BUY ? Side.BUY : Side.SELL);
    }
}
