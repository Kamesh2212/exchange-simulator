// dto/external/CashRequest.java
package banking.orderservice.dto.external;

import lombok.*;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CashRequest {
    private BigDecimal amount;
}