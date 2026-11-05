package tradeexchange.exchangeservice.domain.Enum;

public enum OrderStatus {
    RECEIVED,       // accepted by gateway, not yet in engine
    ACCEPTED,       // in the order book, resting
    PARTIAL_FILL,   // some quantity filled, remainder resting
    FILLED,         // completely filled
    CANCELLED,      // cancelled by client request
    REJECTED,       // failed validation or FOK couldn't fill
    EXPIRED         // GTD order past its expiry time
}