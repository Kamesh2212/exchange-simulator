package banking.orderservice.dto.external;

import banking.orderservice.entity.enums.OrderSide;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

/** One execution to settle in portfolio-service (see its FillRequest). */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FillRequest {
    private OrderSide side;
    private UUID instrumentId;
    private String symbol;
    private BigDecimal quantity;
    private BigDecimal price;
    private BigDecimal releaseReservedCash;   // BUY only
    private BigDecimal fee;                   // exchange fee for this fill (both sides)
}
