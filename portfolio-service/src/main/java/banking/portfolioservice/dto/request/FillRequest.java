package banking.portfolioservice.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One execution (fill) to settle against the portfolio, atomically:
 * BUY  — release {@code releaseReservedCash} from the cash reservation, pay quantity*price, add shares.
 * SELL — release quantity from the share reservation, remove shares, receive quantity*price,
 *        book realized P&L against average cost.
 * Either side also pays {@code fee}: it leaves cash, is booked against realized P&L and is added
 * to the portfolio's fees paid. Average cost stays the plain price, so fees show up only once.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FillRequest {

    public enum Side { BUY, SELL }

    @NotNull
    private Side side;

    @NotNull
    private UUID instrumentId;

    @NotBlank
    private String symbol;

    @NotNull
    @DecimalMin(value = "0.0001", message = "Quantity must be greater than zero")
    private BigDecimal quantity;

    @NotNull
    @DecimalMin(value = "0.0", message = "Price cannot be negative")
    private BigDecimal price;

    /** BUY only: how much of the order's cash reservation this fill consumes. */
    @DecimalMin(value = "0.0")
    private BigDecimal releaseReservedCash;

    /** Exchange fee for this fill (either side); paid from cash and booked as a realized loss. */
    @DecimalMin(value = "0.0", message = "Fee cannot be negative")
    private BigDecimal fee;
}
