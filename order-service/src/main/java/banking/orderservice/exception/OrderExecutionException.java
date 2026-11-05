package banking.orderservice.exception;

public class OrderExecutionException extends RuntimeException {
    public OrderExecutionException(String message) { super(message); }
}