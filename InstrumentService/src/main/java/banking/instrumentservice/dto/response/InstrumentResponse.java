// response/InstrumentResponse.java
package banking.instrumentservice.dto.response;

import banking.instrumentservice.entity.enums.InstrumentType;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InstrumentResponse {
    private UUID id;
    private String symbol;
    private String name;
    private InstrumentType instrumentType;
    private String exchange;
    private String currency;
    private BigDecimal lotSize;
    private boolean active;
    private LocalDateTime createdAt;
}