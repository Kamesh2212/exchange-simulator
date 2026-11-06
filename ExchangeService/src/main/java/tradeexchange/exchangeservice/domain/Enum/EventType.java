package tradeexchange.exchangeservice.domain.Enum;

public enum EventType {
    NEW_ORDER,
    CANCEL_ORDER,
    AMEND_ORDER,   // quantity/price change — rare but needed
    SESSION_LOGOUT, // a broker disconnected: cancel all of its resting orders
    TIMER           // periodic: end auctions whose time is up (on the matching thread)
}