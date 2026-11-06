package banking.orderservice.entity;

import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderStatus;
import banking.orderservice.entity.enums.OrderType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "orders")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private UUID portfolioId;

    @Column(nullable = false)
    private UUID instrumentId;

    @Column(nullable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderSide side;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderType orderType;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(precision = 19, scale = 4)
    private BigDecimal price;

    // STOP / STOP_LIMIT: the trade price that sets the order off
    @Column(precision = 19, scale = 4)
    private BigDecimal stopPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @ColumnDefault("'GTC'")
    @Builder.Default
    private banking.orderservice.entity.enums.TimeInForce timeInForce = banking.orderservice.entity.enums.TimeInForce.GTC;

    // quantity filled so far (sum of all executions)
    @Column(nullable = false, precision = 19, scale = 4)
    @ColumnDefault("0")
    @Builder.Default
    private BigDecimal filledQuantity = BigDecimal.ZERO;

    // BUY only: cash reserved in the portfolio when the order was placed
    @Column(precision = 19, scale = 4)
    private BigDecimal reservedCash;

    // BUY only: how much of reservedCash has been released back (per fill / at the end)
    @Column(nullable = false, precision = 19, scale = 4)
    @ColumnDefault("0")
    @Builder.Default
    private BigDecimal reservedCashReleased = BigDecimal.ZERO;

    // set once the leftover reservation has been handed back (terminal states)
    @Column(nullable = false)
    @ColumnDefault("false")
    @Builder.Default
    private boolean reservationReleased = false;

    // set once portfolio-service confirmed the leftover release; retried in the background until then
    @Column(nullable = false)
    @ColumnDefault("true")
    @Builder.Default
    private boolean reservationReturned = false;

    // volume-weighted average fill price
    @Column(precision = 19, scale = 4)
    private BigDecimal executedPrice;

    // sum of quantity * price over all fills
    @Column(precision = 19, scale = 4)
    private BigDecimal totalValue;

    // sum of the exchange fees charged on this order's fills
    @Column(nullable = false, precision = 19, scale = 4)
    @ColumnDefault("0")
    @Builder.Default
    private BigDecimal feesPaid = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Column
    private String failureReason;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @Column
    private LocalDateTime executedAt;

    @Version
    private Long version;

    public boolean isTerminal() {
        return status == banking.orderservice.entity.enums.OrderStatus.FILLED
                || status == banking.orderservice.entity.enums.OrderStatus.CANCELLED
                || status == banking.orderservice.entity.enums.OrderStatus.FAILED;
    }

    public BigDecimal getRemainingQuantity() {
        return quantity.subtract(filledQuantity);
    }
}
