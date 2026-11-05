package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

import java.util.List;
import java.util.Random;

/** A simulated market participant. Each subclass is one trading style. */
public abstract class Agent {

    protected final String id;
    protected final Random rng;
    protected final AgentAccount account = new AgentAccount();

    protected Agent(String id, Random rng) {
        this.id = id;
        this.rng = rng;
    }

    public abstract String type();

    /** Called once per tick for each instrument. */
    public abstract void onTick(TickContext ctx, OrderSender out);

    public String id() { return id; }
    public AgentAccount account() { return account; }

    // ---- helpers for subclasses ----

    protected List<OpenOrder> working(String symbol, Side side) {
        return account.openOrders().stream()
                .filter(o -> o.symbol.equals(symbol) && o.side == side && !o.cancelRequested)
                .toList();
    }

    protected List<OpenOrder> working(String symbol) {
        return account.openOrders().stream()
                .filter(o -> o.symbol.equals(symbol) && !o.cancelRequested)
                .toList();
    }

    protected void cancel(OrderSender out, OpenOrder o) {
        account.markCancelRequested(o);
        out.cancel(this, o);
    }

    protected int between(int lo, int hi) {
        return lo + rng.nextInt(hi - lo + 1);
    }
}
