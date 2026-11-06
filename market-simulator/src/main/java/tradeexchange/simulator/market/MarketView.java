package tradeexchange.simulator.market;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * What every participant can see for one instrument: top of book from the exchange's
 * depth feed and recent trade prints. Updated only on the simulation thread.
 */
public class MarketView {

    private static final int HISTORY = 200;

    public record Level(double price, double quantity) {}

    private final String symbol;
    private final double initialPrice;
    private List<Level> bids = List.of();
    private List<Level> asks = List.of();
    private double lastTrade = Double.NaN;
    private String phase = "CONTINUOUS";
    private long tradeCount;
    private double volume;
    private final Deque<Double> recentTrades = new ArrayDeque<>();
    // net aggressive volume (buyer-initiated minus seller-initiated), fading each tick
    private double signedFlow;
    static final double FLOW_DECAY = 0.90;

    public MarketView(String symbol, double initialPrice) {
        this.symbol = symbol;
        this.initialPrice = initialPrice;
    }

    public void onDepth(List<Level> bids, List<Level> asks) {
        this.bids = List.copyOf(bids);
        this.asks = List.copyOf(asks);
    }

    /** OPENING_AUCTION, CONTINUOUS or HALTED, from the exchange's depth feed. */
    public void onPhase(String phase) {
        this.phase = phase == null || phase.isBlank() ? "CONTINUOUS" : phase;
    }

    public String phase() { return phase; }

    /** True when orders trade as they arrive (not in an auction or a halt). */
    public boolean isOpen() { return "CONTINUOUS".equals(phase); }

    public void onTrade(double price, double quantity) {
        onTrade(price, quantity, 0);
    }

    /** @param aggressorSign +1 if a buyer lifted the offer, -1 if a seller hit the bid, 0 if unknown */
    public void onTrade(double price, double quantity, int aggressorSign) {
        signedFlow += aggressorSign * quantity;
        lastTrade = price;
        tradeCount++;
        volume += quantity;
        recentTrades.addLast(price);
        if (recentTrades.size() > HISTORY) recentTrades.removeFirst();
    }

    /** Called once per tick: older flow matters less. */
    public void decayFlow() {
        signedFlow *= FLOW_DECAY;
    }

    /** Positive when buyers have recently been paying up, negative when sellers have been hitting bids. */
    public double signedFlow() { return signedFlow; }

    public String symbol() { return symbol; }
    public List<Level> bids() { return bids; }
    public List<Level> asks() { return asks; }
    public long tradeCount() { return tradeCount; }
    public double volume() { return volume; }

    public double bestBid() { return bids.isEmpty() ? Double.NaN : bids.get(0).price(); }
    public double bestAsk() { return asks.isEmpty() ? Double.NaN : asks.get(0).price(); }
    public double lastTrade() { return lastTrade; }

    public double mid() {
        double b = bestBid(), a = bestAsk();
        return Double.isNaN(b) || Double.isNaN(a) ? Double.NaN : (a + b) / 2;
    }

    /**
     * Best available estimate of the current price, from what a participant can observe:
     * a blend of mid and last trade, falling back to whichever exists, then the opening price.
     */
    public double reference() {
        double mid = mid();
        if (!Double.isNaN(mid) && !Double.isNaN(lastTrade)) return (mid + lastTrade) / 2;
        if (!Double.isNaN(mid)) return mid;
        if (!Double.isNaN(lastTrade)) return lastTrade;
        return initialPrice;
    }

    /** Mean of the last n trade prices, or NaN if fewer than n trades have printed. */
    public double movingAverage(int n) {
        if (recentTrades.size() < n) return Double.NaN;
        double sum = 0;
        var it = recentTrades.descendingIterator();
        for (int i = 0; i < n; i++) sum += it.next();
        return sum / n;
    }
}
