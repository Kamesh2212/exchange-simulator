package tradeexchange.exchangeservice.rules;

import java.math.BigDecimal;

/**
 * How an instrument's trading day is organised: an opening auction, and circuit breakers that
 * pause trading after a sharp move and reopen it with an auction.
 *
 * @param openingAuctionMs how long a new instrument collects orders before its first uncross
 *                         (0 = start trading straight away)
 * @param breakerMove      a price range within {@code breakerWindowMs} at least this large, as a
 *                         fraction (0.05 = 5%), halts the instrument (null = no circuit breaker)
 * @param breakerWindowMs  the look-back window for the circuit breaker
 * @param haltMs           how long a halt lasts; it ends with an auction
 */
public record SessionRules(long openingAuctionMs,
                           BigDecimal breakerMove,
                           long breakerWindowMs,
                           long haltMs) {

    /** No auctions and no circuit breakers: continuous trading from the first order. */
    public static final SessionRules NONE = new SessionRules(0, null, 0, 0);

    /** 30 s opening auction; a 5% move within 60 s halts trading for 2 minutes. */
    public static final SessionRules DEFAULT = new SessionRules(30_000, new BigDecimal("0.05"), 60_000, 120_000);

    public SessionRules {
        if (openingAuctionMs < 0 || breakerWindowMs < 0 || haltMs < 0) {
            throw new IllegalArgumentException("Durations cannot be negative");
        }
        if (breakerMove != null && breakerMove.signum() <= 0) breakerMove = null;
        if (breakerMove != null && (breakerWindowMs == 0 || haltMs == 0)) {
            throw new IllegalArgumentException("A circuit breaker needs a window and a halt duration");
        }
    }

    public boolean hasBreaker() {
        return breakerMove != null;
    }
}
