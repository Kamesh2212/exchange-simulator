package tradeexchange.simulator.engine;

import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;

/** The connection to the exchange (FIX in production, a fake in tests). */
public interface OrderGateway {

    /** IOC / FOK are limit orders that never rest; STOP / STOP_LIMIT wait for a trade at their stop price. */
    enum Kind { LIMIT, IOC, FOK, MARKET, STOP, STOP_LIMIT }

    boolean isConnected();

    /** @param price ignored for MARKET and STOP */
    boolean newOrder(String orderId, String account, String symbol, Side side, Kind kind,
                     BigDecimal price, BigDecimal quantity);

    /** With a stop price, for STOP / STOP_LIMIT (only backtests support them; the simulated traders don't use them). */
    default boolean newOrder(String orderId, String account, String symbol, Side side, Kind kind,
                             BigDecimal price, BigDecimal stopPrice, BigDecimal quantity) {
        if (stopPrice != null || kind == Kind.STOP || kind == Kind.STOP_LIMIT) {
            throw new UnsupportedOperationException("Stop orders are not supported by this gateway");
        }
        return newOrder(orderId, account, symbol, side, kind, price, quantity);
    }

    boolean cancel(String orderId, String symbol, Side side, BigDecimal quantity);
}
