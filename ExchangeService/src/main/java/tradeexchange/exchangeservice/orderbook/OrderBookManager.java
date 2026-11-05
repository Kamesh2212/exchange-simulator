package tradeexchange.exchangeservice.orderbook;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

@Component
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
}