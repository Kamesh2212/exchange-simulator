package tradeexchange.exchangeservice.rules;

/** Where an instrument is in its trading day. */
public enum TradingPhase {
    /** Orders are collected without trading, then all matched at one price when it ends. */
    OPENING_AUCTION,
    /** Normal trading: every order is matched as it arrives. */
    CONTINUOUS,
    /** A circuit breaker tripped: trading is paused while orders are collected, then it reopens with an auction. */
    HALTED;

    public boolean isAuction() {
        return this != CONTINUOUS;
    }
}
