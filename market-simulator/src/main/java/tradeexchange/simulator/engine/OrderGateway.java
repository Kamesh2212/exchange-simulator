package tradeexchange.simulator.engine;

import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;

/** The connection to the exchange (FIX in production, a fake in tests). */
public interface OrderGateway {

    enum Kind { LIMIT, IOC, MARKET }

    boolean isConnected();

    /** @param price ignored for MARKET */
    boolean newOrder(String orderId, String account, String symbol, Side side, Kind kind,
                     BigDecimal price, BigDecimal quantity);

    boolean cancel(String orderId, String symbol, Side side, BigDecimal quantity);
}
