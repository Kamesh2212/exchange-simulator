// dto/external/PortfolioResponse.java
package banking.orderservice.dto.external;

import lombok.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PortfolioResponse {
    private UUID id;
    private UUID userId;
    private BigDecimal cashBalance;
    private String currency;
    private List<PositionResponse> positions;  // add this

}