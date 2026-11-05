package tradeexchange.exchangeservice.kafka;

import java.math.BigDecimal;
import java.util.List;

/**
 * Level-2 snapshot of one instrument's order book, published to Kafka topic
 * {@code book.depth} after every change (new resting order, trade, cancel).
 * Bids are sorted best (highest) first, asks best (lowest) first.
 */
public record BookDepthEvent(String instrumentId,
                             long sequence,
                             long timestamp,
                             List<Level> bids,
                             List<Level> asks) {

    public record Level(BigDecimal price, BigDecimal quantity, int orders) {}
}
