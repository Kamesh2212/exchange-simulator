// request/UpdatePositionRequest.java
package banking.portfolioservice.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
public class UpdatePositionRequest {

    @NotNull
    private UUID instrumentId;

    @NotBlank
    private String symbol;

    @NotNull
    private BigDecimal quantity;

    @NotNull
    private BigDecimal price;
}