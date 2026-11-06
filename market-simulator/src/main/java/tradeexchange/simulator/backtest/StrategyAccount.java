package tradeexchange.simulator.backtest;

import tradeexchange.simulator.market.Side;

import java.util.*;
import java.util.function.ToDoubleFunction;

/**
 * The backtested strategy's money, applying the same rules as a real user's account
 * (portfolio-service): an order reserves what it could spend — cash for a BUY (limit x qty,
 * or price + 10% for MARKET), shares for a SELL — no short selling, each fill settles at once,
 * and whatever is still reserved is released when the order finishes.
 *
 * Exchange fees work as in portfolio-service: a BUY also reserves its worst-case fee (taker
 * rate); each fill's fee leaves cash and counts against realized P&L.
 */
public class StrategyAccount {

    static final double MARKET_BUY_BUFFER = 1.10;

    public static class Position {
        double quantity;
        double reserved;   // shares held for open SELL orders
        double averageCost;

        public double quantity() { return quantity; }
        public double available() { return quantity - reserved; }
        public double averageCost() { return averageCost; }
    }

    public static class Working {
        final String id;
        final String symbol;
        final Side side;
        final String type;
        final double price;          // NaN for MARKET
        final double quantity;
        double remaining;
        final double reservedPerUnit; // BUY: cash reserved per share
        double stopPrice = Double.NaN; // STOP / STOP_LIMIT: the trigger

        Working(String id, String symbol, Side side, String type, double price, double quantity, double reservedPerUnit) {
            this.id = id;
            this.symbol = symbol;
            this.side = side;
            this.type = type;
            this.price = price;
            this.quantity = quantity;
            this.remaining = quantity;
            this.reservedPerUnit = reservedPerUnit;
        }

        public String id() { return id; }
        public String symbol() { return symbol; }
        public Side side() { return side; }
        public String type() { return type; }
        public double price() { return price; }
        public double quantity() { return quantity; }
        public double remaining() { return remaining; }
        public double stopPrice() { return stopPrice; }
    }

    private final double takerFeeRate;
    private double cash;
    private double reservedCash;
    private double feesPaid;
    private double realizedPnl;
    private long fills;
    private int winningSells;
    private int losingSells;
    private final Map<String, Position> positions = new LinkedHashMap<>();
    private final Map<String, Working> working = new LinkedHashMap<>();

    public StrategyAccount(double startingCash) {
        this(startingCash, 0);
    }

    public StrategyAccount(double startingCash, double takerFeeRate) {
        this.cash = startingCash;
        this.takerFeeRate = takerFeeRate;
    }

    /**
     * Checks and reserves for a new order. Returns null if accepted, else the reason.
     * @param reference current price, used to reserve for MARKET buys
     */
    public String reserve(String id, String symbol, Side side, String type, double price, double quantity, double reference) {
        return reserve(id, symbol, side, type, price, Double.NaN, quantity, reference);
    }

    /**
     * @param stopPrice STOP / STOP_LIMIT trigger. A STOP buy becomes a MARKET order when it fires,
     *                  so it reserves like one, against the higher of its stop and the current price.
     */
    public String reserve(String id, String symbol, Side side, String type, double price, double stopPrice,
                          double quantity, double reference) {
        String error = reserveFunds(id, symbol, side, type, price, stopPrice, quantity, reference);
        Working w = working.get(id);
        if (error == null && w != null) w.stopPrice = stopPrice;
        return error;
    }

    private String reserveFunds(String id, String symbol, Side side, String type, double price, double stopPrice,
                                double quantity, double reference) {
        if (side == Side.BUY) {
            double marketLike = "STOP".equals(type)
                    ? Math.max(stopPrice, Double.isNaN(reference) ? stopPrice : reference) : reference;
            boolean noLimit = "MARKET".equals(type) || "STOP".equals(type);
            double unit = (noLimit ? marketLike * MARKET_BUY_BUFFER : price) * (1 + takerFeeRate);
            if (!(unit > 0)) return "No market price for " + symbol + " yet";
            double need = unit * quantity;
            if (need > availableCash() + 1e-9) {
                return String.format("Insufficient available cash: need %.2f, have %.2f", need, availableCash());
            }
            reservedCash += need;
            working.put(id, new Working(id, symbol, side, type, price, quantity, unit));
        } else {
            Position p = positions.get(symbol);
            double available = p == null ? 0 : p.available();
            if (quantity > available + 1e-9) {
                return String.format("Can only sell %.0f %s (short selling is not supported)", available, symbol);
            }
            p.reserved += quantity;
            working.put(id, new Working(id, symbol, side, type, price, quantity, 0));
        }
        return null;
    }

    /** A fill for one of our orders, without a fee. */
    public void onFill(String id, double qty, double price, double leaves) {
        onFill(id, qty, price, leaves, 0);
    }

    /** A fill for one of our orders; {@code fee} is paid from cash and booked against realized P&L. */
    public void onFill(String id, double qty, double price, double leaves, double fee) {
        Working w = working.get(id);
        if (w == null) return;
        fills++;
        cash -= fee;
        realizedPnl -= fee;
        feesPaid += fee;
        Position p = positions.computeIfAbsent(w.symbol, s -> new Position());
        if (w.side == Side.BUY) {
            reservedCash = Math.max(0, reservedCash - w.reservedPerUnit * qty);
            cash -= qty * price;
            double total = p.quantity + qty;
            p.averageCost = (p.averageCost * p.quantity + price * qty) / total;
            p.quantity = total;
        } else {
            double pnl = (price - p.averageCost) * qty;
            realizedPnl += pnl;
            pnl -= fee;   // a winning sell is one that made money after its fee
            if (pnl > 0) winningSells++; else if (pnl < 0) losingSells++;
            cash += qty * price;
            p.quantity -= qty;
            p.reserved = Math.max(0, p.reserved - qty);
            if (p.quantity <= 1e-9 && p.reserved <= 1e-9) positions.remove(w.symbol);
        }
        w.remaining = leaves;
        if (leaves <= 1e-9) working.remove(id);
    }

    /** The order stopped working (cancelled, rejected, IOC/MARKET remainder): release what's left. */
    public void onDone(String id) {
        Working w = working.remove(id);
        if (w == null || w.remaining <= 1e-9) return;
        if (w.side == Side.BUY) {
            reservedCash = Math.max(0, reservedCash - w.reservedPerUnit * w.remaining);
        } else {
            Position p = positions.get(w.symbol);
            if (p != null) {
                p.reserved = Math.max(0, p.reserved - w.remaining);
                if (p.quantity <= 1e-9 && p.reserved <= 1e-9) positions.remove(w.symbol);
            }
        }
    }

    /** Cash plus positions valued at {@code mark}. */
    public double equity(ToDoubleFunction<String> mark) {
        double value = cash;
        for (var e : positions.entrySet()) {
            double px = mark.applyAsDouble(e.getKey());
            value += e.getValue().quantity * (Double.isNaN(px) ? e.getValue().averageCost : px);
        }
        return value;
    }

    public double unrealizedPnl(ToDoubleFunction<String> mark) {
        double u = 0;
        for (var e : positions.entrySet()) {
            double px = mark.applyAsDouble(e.getKey());
            if (!Double.isNaN(px)) u += (px - e.getValue().averageCost) * e.getValue().quantity;
        }
        return u;
    }

    public double cash() { return cash; }
    public double reservedCash() { return reservedCash; }
    public double availableCash() { return cash - reservedCash; }
    public double realizedPnl() { return realizedPnl; }
    public double feesPaid() { return feesPaid; }
    public long fills() { return fills; }
    public int winningSells() { return winningSells; }
    public int losingSells() { return losingSells; }
    public Map<String, Position> positions() { return positions; }
    public Collection<Working> working() { return working.values(); }
    public boolean isWorking(String id) { return working.containsKey(id); }
    public Working workingOrder(String id) { return working.get(id); }
}
