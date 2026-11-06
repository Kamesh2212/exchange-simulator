package tradeexchange.exchangeservice.matching;

import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.rules.TradingPhase;

import java.math.BigDecimal;
import java.util.List;

/**
 * An auction that has just ended: every crossing order traded at one {@code price}
 * (null if nothing crossed), and the instrument is now trading continuously.
 * Both sides of each trade are resting orders, so both get a fill report.
 *
 * @param ended which auction ended (opening auction, or the auction ending a halt)
 * @param triggered stop orders the auction price set off, each processed as its own order
 */
public record AuctionResult(String instrumentId, TradingPhase ended, BigDecimal price,
                            BigDecimal volume, List<Trade> trades, List<MatchResult> triggered) {

    public boolean hasTraded() {
        return !trades.isEmpty();
    }

    public List<Trade> getTradesOrEmpty() {
        return trades == null ? List.of() : trades;
    }
}
