package tradeexchange.simulator.agent;

import tradeexchange.simulator.market.Side;

/** How agents act. Implemented by the simulation engine, which forwards to the exchange. */
public interface OrderSender {

    /** Good-till-cancelled limit order; returns the order id (null if it couldn't be sent). */
    String limit(Agent agent, String symbol, Side side, double price, double quantity);

    /** Immediate-or-cancel limit: trades what it can at {@code price} or better, never rests. */
    String ioc(Agent agent, String symbol, Side side, double price, double quantity);

    String market(Agent agent, String symbol, Side side, double quantity);

    void cancel(Agent agent, OpenOrder order);
}
