package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

/** An order an agent has working at the exchange. Mutated only on the simulation thread. */
public class OpenOrder {

    public final String id;
    public final String symbol;
    public final Side side;
    public final double price;      // NaN for MARKET
    public final long placedTick;
    double remaining;
    boolean cancelRequested;

    public OpenOrder(String id, String symbol, Side side, double price, double quantity, long placedTick) {
        this.id = id;
        this.symbol = symbol;
        this.side = side;
        this.price = price;
        this.remaining = quantity;
        this.placedTick = placedTick;
    }

    public double remaining() { return remaining; }
    public boolean cancelRequested() { return cancelRequested; }
}
