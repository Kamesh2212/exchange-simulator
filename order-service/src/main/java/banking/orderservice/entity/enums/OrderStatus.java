package banking.orderservice.entity.enums;

public enum OrderStatus {
    PENDING,           // created, not yet sent
    EXECUTING,         // working at the exchange, nothing filled yet
    PARTIALLY_FILLED,  // working, some quantity filled
    PENDING_CANCEL,    // cancel requested, waiting for the exchange to confirm
    FILLED,            // terminal
    CANCELLED,         // terminal (may have partial fills)
    FAILED             // terminal (rejected / could not be sent)
}