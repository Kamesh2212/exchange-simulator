// dto/external/UpdatePositionRequest.java
package banking.orderservice.dto.external;

import lombok.*;
import java.math.BigDecimal;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class UpdatePositionRequest {
    private UUID instrumentId;
    private String symbol;
    private BigDecimal quantity;
    private BigDecimal price;
}