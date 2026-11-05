package tradeexchange.exchangeservice.domain;

import lombok.Getter;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
public class Trade {

    /**
     * State of one side's order immediately after this fill — what an
     * ExecutionReport for that order needs (CumQty, LeavesQty, AvgPx), plus the fee this
     * order pays for this fill (maker or taker rate; zero when the market has no fees).
     */
    public record FillState(String orderId, String clientId, OrderSide side,
                            BigDecimal cumQty, BigDecimal leavesQty, BigDecimal avgPx,
                            BigDecimal fee) {
        public boolean isFullyFilled() {
            return leavesQty.signum() == 0;
        }
    }

    private final String tradeId;
    private final long sequenceNumber;
    private final String takerOrderId;
    private final String makerOrderId;
    private final String takerClientId;
    private final String makerClientId;
    private final String instrumentId;
    private final BigDecimal executionPrice;
    private final BigDecimal quantity;
    private final OrderSide aggressorSide;
    private final long executedAt;
    private final FillState taker;
    private final FillState maker;

    public Trade(long sequenceNumber,
                 String instrumentId,
                 BigDecimal executionPrice, BigDecimal quantity,
                 FillState taker, FillState maker) {
        this.tradeId        = UUID.randomUUID().toString();
        this.sequenceNumber = sequenceNumber;
        this.takerOrderId   = taker.orderId();
        this.makerOrderId   = maker.orderId();
        this.takerClientId  = taker.clientId();
        this.makerClientId  = maker.clientId();
        this.instrumentId   = instrumentId;
        this.executionPrice = executionPrice;
        this.quantity       = quantity;
        this.aggressorSide  = taker.side();
        this.taker          = taker;
        this.maker          = maker;
        this.executedAt     = System.currentTimeMillis();
    }
}
