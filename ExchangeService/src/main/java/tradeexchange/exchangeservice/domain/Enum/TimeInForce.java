package tradeexchange.exchangeservice.domain.Enum;

public enum TimeInForce {
    GTC,  // Good Till Cancelled
    DAY,  // expires end of trading day
    GTD,  // Good Till Date — has explicit expiry timestamp
    IOC,  // mirrors OrderType.IOC (some systems model it here instead)
    FOK   // mirrors OrderType.FOK
}