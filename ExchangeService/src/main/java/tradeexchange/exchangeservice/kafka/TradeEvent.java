package tradeexchange.exchangeservice.kafka;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TradeEvent {
    private String tradeId;
    private String instrumentId;
    private BigDecimal executionPrice;
    private BigDecimal quantity;
    private OrderSide aggressorSide;
    private String takerOrderId;
    private String makerOrderId;
    private long executedAt;
}