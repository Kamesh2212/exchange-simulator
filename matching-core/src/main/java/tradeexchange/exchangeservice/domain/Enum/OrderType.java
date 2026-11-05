package tradeexchange.exchangeservice.domain.Enum;

public enum OrderType {
    LIMIT,      // rest in book if not immediately matchable
    MARKET,     // match at any price, no resting
    IOC,        // Immediate Or Cancel — fill what you can, cancel rest
    FOK,        // Fill Or Kill — fill everything or reject entirely
    STOP,       // triggers a MARKET order when price hits stop level
    STOP_LIMIT  // triggers a LIMIT order when price hits stop level
}