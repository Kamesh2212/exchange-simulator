package tradeexchange.simulator.engine;

import tradeexchange.simulator.market.MarketView;

import java.util.List;

/** Inputs to the simulation, queued from FIX / Kafka threads and applied on the sim thread. */
public sealed interface SimEvent permits SimEvent.Depth, SimEvent.TradePrint, SimEvent.Fill,
        SimEvent.SessionReset, SimEvent.OrderDone {

    /** Order-book snapshot from the exchange's {@code book.depth} feed. */
    record Depth(String symbol, List<MarketView.Level> bids, List<MarketView.Level> asks, String phase)
            implements SimEvent {
        /** A snapshot of an instrument trading continuously. */
        public Depth(String symbol, List<MarketView.Level> bids, List<MarketView.Level> asks) {
            this(symbol, bids, asks, "CONTINUOUS");
        }
    }

    /** A trade printed on the exchange (anyone's, including real users'). */
    record TradePrint(String symbol, double price, double quantity, int aggressorSign) implements SimEvent {}

    /** One of our orders was (partly) filled; {@code fee} is the exchange fee it paid for this fill. */
    record Fill(String orderId, double quantity, double price, double leaves, double fee) implements SimEvent {}

    /**
     * Our FIX session (re)connected. The exchange cancels a broker's orders when it
     * disconnects (and forgets everything if it restarts), so nothing we had is still working.
     */
    record SessionReset() implements SimEvent {}

    /** One of our agents' orders stopped working: cancelled, rejected or expired. */
    record OrderDone(String orderId, boolean rejected, String reason) implements SimEvent {}
}
