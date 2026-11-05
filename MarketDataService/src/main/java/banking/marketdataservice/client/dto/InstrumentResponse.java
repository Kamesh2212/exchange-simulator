package banking.marketdataservice.client.dto;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class InstrumentResponse {
    private String symbol;
    private BigDecimal referencePrice;
    private boolean active;
}