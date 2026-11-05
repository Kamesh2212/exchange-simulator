package banking.marketdataservice.kafka;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class TradeEvent {
    private String tradeId;
    private String instrumentId;
    private BigDecimal executionPrice;
    private BigDecimal quantity;
    private String aggressorSide;
    private String takerOrderId;
    private String makerOrderId;
    private long executedAt;
}