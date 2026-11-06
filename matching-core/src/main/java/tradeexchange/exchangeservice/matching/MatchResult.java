package tradeexchange.exchangeservice.matching;

import tradeexchange.exchangeservice.domain.Enum.OrderStatus;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.domain.Trade;

import java.util.List;

public class MatchResult {

    private final Order order;
    private final List<Trade> trades;
    private final OrderStatus finalStatus;
    private final String rejectReason;
    // true when part of the order filled and the rest was cancelled instead of resting (IOC / MARKET)
    private final boolean remainderCancelled;

    private MatchResult(Order order, List<Trade> trades,
                        OrderStatus finalStatus, String rejectReason) {
        this(order, trades, finalStatus, rejectReason, false);
    }

    private MatchResult(Order order, List<Trade> trades, OrderStatus finalStatus,
                        String rejectReason, boolean remainderCancelled) {
        this.order = order;
        this.trades = trades;
        this.finalStatus = finalStatus;
        this.rejectReason = rejectReason;
        this.remainderCancelled = remainderCancelled;
    }

    public static MatchResult accepted(Order order, List<Trade> trades) {
        return new MatchResult(order, trades, OrderStatus.ACCEPTED, null);
    }

    public static MatchResult filled(Order order, List<Trade> trades) {
        return new MatchResult(order, trades, OrderStatus.FILLED, null);
    }

    public static MatchResult partialFill(Order order, List<Trade> trades) {
        return new MatchResult(order, trades, OrderStatus.PARTIAL_FILL, null);
    }

    public static MatchResult partialFillRemainderCancelled(Order order, List<Trade> trades) {
        return new MatchResult(order, trades, OrderStatus.PARTIAL_FILL, null, true);
    }

    public static MatchResult rejected(Order order, String reason) {
        return new MatchResult(order, List.of(), OrderStatus.REJECTED, reason);
    }

    public boolean hasTraded() {
        return trades != null && !trades.isEmpty();
    }

    public boolean isFullyFilled() {
        return finalStatus == OrderStatus.FILLED;
    }

    public Order getOrder() { return order; }
    public List<Trade> getTrades() { return trades; }
    public OrderStatus getFinalStatus() { return finalStatus; }
    public String getRejectReason() { return rejectReason; }
    public boolean isRemainderCancelled() { return remainderCancelled; }

    // stop orders this order's trades triggered, each processed as its own order (in firing order)
    private final List<MatchResult> triggered = new java.util.ArrayList<>();

    /** Results of STOP / STOP_LIMIT orders that fired because of this order's trades. */
    public List<MatchResult> getTriggered() { return triggered; }

    public void addTriggered(List<MatchResult> results) { triggered.addAll(results); }
}