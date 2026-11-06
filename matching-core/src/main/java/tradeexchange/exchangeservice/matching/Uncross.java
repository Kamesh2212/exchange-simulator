package tradeexchange.exchangeservice.matching;

import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.PriceLevel;

import java.math.BigDecimal;
import java.util.List;
import java.util.TreeSet;

/**
 * The price an auction would trade at right now: the one that trades the most shares; if
 * several do, the one leaving the smallest imbalance between buyers and sellers; then the one
 * closest to the reference price (the last trade); then the lower one.
 *
 * @param price  the uncross price
 * @param volume how many shares would trade at it
 */
public record Uncross(BigDecimal price, BigDecimal volume) {

    /** @return the uncross for this book, or null if no buyer and seller cross */
    public static Uncross compute(OrderBook book, BigDecimal reference) {
        List<PriceLevel> bids = book.getBidLevels();   // highest first
        List<PriceLevel> asks = book.getAskLevels();   // lowest first
        if (bids.isEmpty() || asks.isEmpty() || bids.get(0).price.compareTo(asks.get(0).price) < 0) {
            return null;
        }

        // every executable price lies between the best ask and the best bid, at some order's limit
        BigDecimal low = asks.get(0).price;
        BigDecimal high = bids.get(0).price;
        TreeSet<BigDecimal> candidates = new TreeSet<>();
        for (PriceLevel l : bids) if (l.price.compareTo(low) >= 0) candidates.add(l.price);
        for (PriceLevel l : asks) if (l.price.compareTo(high) <= 0) candidates.add(l.price);

        BigDecimal bestPrice = null, bestVolume = BigDecimal.ZERO, bestImbalance = null, bestDistance = null;
        for (BigDecimal p : candidates) {
            BigDecimal buy = BigDecimal.ZERO, sell = BigDecimal.ZERO;
            for (PriceLevel l : bids) {
                if (l.price.compareTo(p) < 0) break;
                buy = buy.add(l.getTotalQuantity());
            }
            for (PriceLevel l : asks) {
                if (l.price.compareTo(p) > 0) break;
                sell = sell.add(l.getTotalQuantity());
            }
            BigDecimal volume = buy.min(sell);
            BigDecimal imbalance = buy.subtract(sell).abs();
            BigDecimal distance = reference == null ? BigDecimal.ZERO : p.subtract(reference).abs();

            int byVolume = volume.compareTo(bestVolume);
            boolean better = bestPrice == null ? volume.signum() > 0
                    : byVolume > 0
                    || (byVolume == 0 && imbalance.compareTo(bestImbalance) < 0)
                    || (byVolume == 0 && imbalance.compareTo(bestImbalance) == 0 && distance.compareTo(bestDistance) < 0);
            if (better) {
                bestPrice = p;
                bestVolume = volume;
                bestImbalance = imbalance;
                bestDistance = distance;
            }
        }
        return bestPrice == null ? null : new Uncross(bestPrice, bestVolume);
    }
}
