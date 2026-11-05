package banking.orderservice.dto.external;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

// dto/external/PositionResponse.java
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PositionResponse {
    private UUID id;
    private UUID instrumentId;
    private String symbol;
    private BigDecimal quantity;
    private BigDecimal averageCost;
}