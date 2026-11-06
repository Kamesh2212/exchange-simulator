package tradeexchange.exchangeservice.kafka;

import java.math.BigDecimal;
import java.util.List;

/**
 * Level-2 snapshot of one instrument's order book, published to Kafka topic
 * {@code book.depth} after every change (new resting order, trade, cancel, phase change).
 * Bids are sorted best (highest) first, asks best (lowest) first.
 *
 * @param phase           OPENING_AUCTION, CONTINUOUS or HALTED
 * @param phaseEndsAt     epoch ms when the current auction ends (0 when trading continuously)
 * @param phaseReason     why the instrument is halted (null otherwise)
 * @param indicativePrice in an auction: the price it would trade at now (null if nothing crosses)
 * @param indicativeVolume in an auction: how many shares would trade at that price
 */
public record BookDepthEvent(String instrumentId,
                             long sequence,
                             long timestamp,
                             List<Level> bids,
                             List<Level> asks,
                             String phase,
                             long phaseEndsAt,
                             String phaseReason,
                             BigDecimal indicativePrice,
                             BigDecimal indicativeVolume) {

    public record Level(BigDecimal price, BigDecimal quantity, int orders) {}
}
