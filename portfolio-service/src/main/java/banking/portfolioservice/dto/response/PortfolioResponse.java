// response/PortfolioResponse.java
package banking.portfolioservice.dto.response;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortfolioResponse {
    private UUID id;
    private UUID userId;
    private BigDecimal cashBalance;
    private BigDecimal reservedCash;
    private BigDecimal availableCash;
    private BigDecimal realizedPnl;     // net of fees
    private BigDecimal feesPaid;
    private String currency;
    private BigDecimal totalMarketValue;
    private BigDecimal totalUnrealizedPnl;
    private BigDecimal totalPortfolioValue;
    private List<PositionResponse> positions;
    private LocalDateTime createdAt;
}