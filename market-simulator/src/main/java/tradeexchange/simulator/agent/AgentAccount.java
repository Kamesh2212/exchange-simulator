package tradeexchange.simulator.agent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * An agent's own books: cash, positions and working orders. Simulated participants are the
 * "rest of the market", so they are not limited by an account balance — their risk is
 * bounded by each strategy's own position limits instead.
 */
public class AgentAccount {

    private double cash;
    private final Map<String, Double> positions = new LinkedHashMap<>();
    private final Map<String, OpenOrder> open = new LinkedHashMap<>();
    private long fills;

    public void track(OpenOrder order) {
        open.put(order.id, order);
    }

    /** Applies a fill; returns true when the order has nothing left working. */
    public boolean onFill(String orderId, double qty, double price, double leaves) {
        OpenOrder o = open.get(orderId);
        if (o == null) return true;
        positions.merge(o.symbol, o.side.sign() * qty, Double::sum);
        cash -= o.side.sign() * qty * price;
        fills++;
        o.remaining = leaves;
        if (leaves <= 1e-9) {
            open.remove(orderId);
            return true;
        }
        return false;
    }

    public void onDone(String orderId) {
        open.remove(orderId);
    }

    public double position(String symbol) {
        return positions.getOrDefault(symbol, 0.0);
    }

    public double cash() { return cash; }
    public long fills() { return fills; }
    public Map<String, Double> positions() { return positions; }
    public Collection<OpenOrder> openOrders() { return open.values(); }

    /** Cash plus positions marked at the given prices — profit/loss since the start (cash starts at 0). */
    public double pnl(ToDoubleFunction<String> mark) {
        double value = cash;
        for (var e : positions.entrySet()) {
            double px = mark.applyAsDouble(e.getKey());
            if (!Double.isNaN(px)) value += e.getValue() * px;
        }
        return value;
    }

    void markCancelRequested(OpenOrder o) {
        o.cancelRequested = true;
    }
}
