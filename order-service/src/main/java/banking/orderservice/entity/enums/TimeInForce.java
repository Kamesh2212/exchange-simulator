package banking.orderservice.entity.enums;

/** How long a LIMIT order may wait. */
public enum TimeInForce {
    GTC,  // good till cancelled: whatever doesn't trade rests in the book (the default)
    IOC,  // immediate or cancel: trade what you can now, cancel the rest
    FOK   // fill or kill: trade all of it now, or none of it
}
