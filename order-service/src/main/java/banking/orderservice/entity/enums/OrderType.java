package banking.orderservice.entity.enums;

public enum OrderType {
    MARKET,      // trade now at the best prices available
    LIMIT,       // trade at this price or better; rests in the book otherwise
    STOP,        // waits until a trade reaches stopPrice, then becomes a MARKET order
    STOP_LIMIT;  // waits until a trade reaches stopPrice, then becomes a LIMIT order at price

    public boolean hasLimitPrice() {
        return this == LIMIT || this == STOP_LIMIT;
    }

    public boolean isStop() {
        return this == STOP || this == STOP_LIMIT;
    }
}
