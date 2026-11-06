package tradeexchange.exchangeservice.fix.publisher;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.kafka.BookDepthEvent;
import tradeexchange.exchangeservice.matching.Uncross;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.PriceLevel;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Publishes a level-2 snapshot (top N price levels per side) to Kafka topic {@code book.depth}
 * after every change to a book. Consumed by the market simulator's agents and, later, the UI.
 *
 * Called on the matching thread, so the snapshot is consistent; the Kafka send is async.
 */
@Slf4j
@Component
public class MarketDepthPublisher {

    public static final String TOPIC = "book.depth";

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final int depth;
    private final AtomicLong sequence = new AtomicLong();

    public MarketDepthPublisher(KafkaTemplate<String, Object> kafkaTemplate,
                                @Value("${exchange.depth.levels:5}") int depth) {
        this.kafkaTemplate = kafkaTemplate;
        this.depth = depth;
    }

    /** @param indicative in an auction, what it would trade at now (null otherwise) */
    public void publish(OrderBook book, Uncross indicative) {
        if (book == null) return;
        BookDepthEvent event = snapshot(book, depth, sequence.incrementAndGet(), indicative);
        kafkaTemplate.send(TOPIC, book.getInstrumentId(), event)
                .whenComplete((r, ex) -> {
                    if (ex != null) log.warn("Depth publish failed for {}: {}", book.getInstrumentId(), ex.getMessage());
                });
    }

    static BookDepthEvent snapshot(OrderBook book, int depth, long seq, Uncross indicative) {
        return new BookDepthEvent(
                book.getInstrumentId(), seq, System.currentTimeMillis(),
                levels(book.topBids(depth)), levels(book.topAsks(depth)),
                book.getPhase().name(), book.getPhaseEndsAt(), book.getPhaseReason(),
                indicative == null ? null : indicative.price(),
                indicative == null ? null : indicative.volume());
    }

    private static List<BookDepthEvent.Level> levels(List<PriceLevel> levels) {
        return levels.stream()
                .map(l -> new BookDepthEvent.Level(l.price, l.getTotalQuantity(), l.getOrderCount()))
                .toList();
    }
}
