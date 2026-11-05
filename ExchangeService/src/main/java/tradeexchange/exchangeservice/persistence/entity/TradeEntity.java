package tradeexchange.exchangeservice.persistence.entity;

import jakarta.persistence.*;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "trades", indexes = {
    @Index(name = "idx_trades_instrument", columnList = "instrument_id"),
    @Index(name = "idx_trades_taker", columnList = "taker_order_id"),
    @Index(name = "idx_trades_maker", columnList = "maker_order_id"),
    @Index(name = "idx_trades_executed_at", columnList = "executed_at")
})
public class TradeEntity {

    @Id
    @Column(name = "trade_id")
    private String tradeId;

    @Column(name = "instrument_id", nullable = false)
    private String instrumentId;

    @Column(name = "taker_order_id", nullable = false)
    private String takerOrderId;

    @Column(name = "maker_order_id", nullable = false)
    private String makerOrderId;

    @Column(name = "taker_client_id", nullable = false)
    private String takerClientId;

    @Column(name = "maker_client_id", nullable = false)
    private String makerClientId;

    @Column(name = "execution_price", nullable = false, precision = 19, scale = 8)
    private BigDecimal executionPrice;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 8)
    private BigDecimal quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "aggressor_side", nullable = false)
    private OrderSide aggressorSide;

    @Column(name = "sequence_number", nullable = false, unique = true)
    private long sequenceNumber;

    @Column(name = "executed_at", nullable = false)
    private Instant executedAt;

    @Column(name = "taker_fee", nullable = false, precision = 19, scale = 4)
    private BigDecimal takerFee = BigDecimal.ZERO;

    @Column(name = "maker_fee", nullable = false, precision = 19, scale = 4)
    private BigDecimal makerFee = BigDecimal.ZERO;

    // JPA requires no-arg constructor
    public TradeEntity() {}

    public BigDecimal getTakerFee() { return takerFee; }
    public void setTakerFee(BigDecimal takerFee) { this.takerFee = takerFee; }

    public BigDecimal getMakerFee() { return makerFee; }
    public void setMakerFee(BigDecimal makerFee) { this.makerFee = makerFee; }

    // getters and setters
    public String getTradeId() { return tradeId; }
    public void setTradeId(String tradeId) { this.tradeId = tradeId; }

    public String getInstrumentId() { return instrumentId; }
    public void setInstrumentId(String instrumentId) { this.instrumentId = instrumentId; }

    public String getTakerOrderId() { return takerOrderId; }
    public void setTakerOrderId(String takerOrderId) { this.takerOrderId = takerOrderId; }

    public String getMakerOrderId() { return makerOrderId; }
    public void setMakerOrderId(String makerOrderId) { this.makerOrderId = makerOrderId; }

    public String getTakerClientId() { return takerClientId; }
    public void setTakerClientId(String takerClientId) { this.takerClientId = takerClientId; }

    public String getMakerClientId() { return makerClientId; }
    public void setMakerClientId(String makerClientId) { this.makerClientId = makerClientId; }

    public BigDecimal getExecutionPrice() { return executionPrice; }
    public void setExecutionPrice(BigDecimal executionPrice) { this.executionPrice = executionPrice; }

    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal quantity) { this.quantity = quantity; }

    public OrderSide getAggressorSide() { return aggressorSide; }
    public void setAggressorSide(OrderSide aggressorSide) { this.aggressorSide = aggressorSide; }

    public long getSequenceNumber() { return sequenceNumber; }
    public void setSequenceNumber(long sequenceNumber) { this.sequenceNumber = sequenceNumber; }

    public Instant getExecutedAt() { return executedAt; }
    public void setExecutedAt(Instant executedAt) { this.executedAt = executedAt; }
}