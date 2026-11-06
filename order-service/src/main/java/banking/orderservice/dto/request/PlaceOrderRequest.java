// request/PlaceOrderRequest.java
package banking.orderservice.dto.request;

import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
public class PlaceOrderRequest {

    @NotNull(message = "User ID is required")
    private UUID userId;

    @NotNull(message = "Portfolio ID is required")
    private UUID portfolioId;

    @NotNull(message = "Instrument ID is required")
    private UUID instrumentId;

    @NotBlank(message = "Symbol is required")
    private String symbol;

    @NotNull(message = "OrderType is required")
    private OrderType orderType;

    @NotNull(message = "OrderSide is required")
    private OrderSide side;

    // Add this field
    @DecimalMin(value = "0.0", message = "Price cannot be negative")
    private BigDecimal price;

    /** STOP / STOP_LIMIT: the trade price that sets the order off. */
    @DecimalMin(value = "0.0", message = "Stop price cannot be negative")
    private BigDecimal stopPrice;

    /** LIMIT only: GTC (default), IOC or FOK. */
    private banking.orderservice.entity.enums.TimeInForce timeInForce;

    @NotNull(message = "Quantity is required")
    @DecimalMin(value = "0.01", message = "Quantity must be greater than zero")
    private BigDecimal quantity;


}