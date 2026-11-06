package tradeexchange.exchangeservice.orderbook;


import java.util.concurrent.ConcurrentHashMap;

public class OrderBookManager {

    private final ConcurrentHashMap<String, OrderBook> books;

    public OrderBookManager() {
        this.books = new ConcurrentHashMap<>();
    }

    public OrderBook getOrCreate(String instrumentId) {
        return books.computeIfAbsent(instrumentId, OrderBook::new);
    }

    public OrderBook get(String instrumentId) {
        return books.get(instrumentId);
    }

    public boolean exists(String instrumentId) {
        return books.containsKey(instrumentId);
    }

    /** Every book, e.g. to end auctions whose time is up. */
    public java.util.Collection<OrderBook> all() {
        return books.values();
    }
}