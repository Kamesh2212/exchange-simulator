package banking.portfolioservice.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/** Reserve / release shares of one symbol for a SELL order. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class SharesRequest {

    @NotBlank
    private String symbol;

    @NotNull
    @DecimalMin(value = "0.0001", message = "Quantity must be greater than zero")
    private BigDecimal quantity;
}
