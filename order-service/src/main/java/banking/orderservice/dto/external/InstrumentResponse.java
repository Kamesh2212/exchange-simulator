// dto/external/InstrumentResponse.java
package banking.orderservice.dto.external;

import lombok.*;
import java.util.UUID;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class InstrumentResponse {
    private UUID id;
    private String symbol;
    private String name;
    private String instrumentType;
    private String exchange;
    private String currency;
    private boolean active;
}