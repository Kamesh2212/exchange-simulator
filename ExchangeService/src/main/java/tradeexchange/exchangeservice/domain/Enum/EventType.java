package tradeexchange.exchangeservice.domain.Enum;

public enum EventType {
    NEW_ORDER,
    CANCEL_ORDER,
    AMEND_ORDER    // quantity/price change — rare but needed
}