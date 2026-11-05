// request/InstrumentRequest.java
package banking.instrumentservice.dto.request;

import banking.instrumentservice.entity.enums.InstrumentType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
public class InstrumentRequest {

    @NotBlank(message = "Symbol is required")
    private String symbol;

    @NotBlank(message = "Name is required")
    private String name;

    @NotNull(message = "Instrument type is required")
    private InstrumentType instrumentType;

    @NotBlank(message = "Exchange is required")
    private String exchange;

    private String currency = "GBP";

    private BigDecimal lotSize = BigDecimal.ONE;
}