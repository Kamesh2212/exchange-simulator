package tradeexchange.exchangeservice.fix.publisher;

import org.springframework.stereotype.Component;
import quickfix.*;
import quickfix.field.*;
import quickfix.fix44.ExecutionReport;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.domain.Trade;

import java.util.UUID;

@Component
public class OrderStatusPublisher {

    // sends an ExecutionReport back to the broker for every order event
    public void publish(MatchResult result, SessionID sessionId) {
        try {
            switch (result.getFinalStatus()) {
                case ACCEPTED     -> sendAck(result, sessionId);
                case FILLED       -> sendFills(result, sessionId);
                case PARTIAL_FILL -> sendFills(result, sessionId);
                case REJECTED     -> sendReject(result, sessionId);
                default           -> { }
            }
        } catch (SessionNotFound e) {
            // broker disconnected between order arriving and report going out
            System.err.println("Session not found when publishing result: " + e.getMessage());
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
            new Side(result.getOrder().getSide() ==
                OrderSide.BUY
                    ? Side.BUY : Side.SELL),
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
    private void sendFills(MatchResult result, SessionID sessionId)
            throws SessionNotFound {

        for (Trade trade : result.getTrades()) {
            sendFill(trade, trade.getTaker(), sessionId);
            // TODO: route by maker's session once multiple brokers can connect;
            // today every order arrives over the same FIX session.
            sendFill(trade, trade.getMaker(), sessionId);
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
            new Side(fill.side() == OrderSide.BUY ? Side.BUY : Side.SELL),
            new LeavesQty(fill.leavesQty().doubleValue()),
            new CumQty(fill.cumQty().doubleValue()),
            new AvgPx(fill.avgPx().doubleValue())
        );

        report.set(new Symbol(trade.getInstrumentId()));
        report.set(new ClOrdID(fill.orderId()));
        report.set(new LastPx(trade.getExecutionPrice().doubleValue()));
        report.set(new LastQty(trade.getQuantity().doubleValue()));

        Session.sendToTarget(report, sessionId);
    }

    // order rejected — FOK failed, no liquidity, validation etc
    private void sendReject(MatchResult result, SessionID sessionId)
            throws SessionNotFound {

        ExecutionReport report = new ExecutionReport(
            new OrderID(result.getOrder().getOrderId()),
            new ExecID(UUID.randomUUID().toString()),
            new ExecType(ExecType.REJECTED),
            new OrdStatus(OrdStatus.REJECTED),
            new Side(result.getOrder().getSide() ==
                OrderSide.BUY
                    ? Side.BUY : Side.SELL),
            new LeavesQty(0),
            new CumQty(0),
            new AvgPx(0)
        );

        report.set(new Symbol(result.getOrder().getInstrumentId()));
        report.set(new ClOrdID(result.getOrder().getOrderId()));
        report.set(new Text(result.getRejectReason()));

        Session.sendToTarget(report, sessionId);
    }
}