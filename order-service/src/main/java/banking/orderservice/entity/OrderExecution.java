package banking.orderservice.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One fill received from the exchange. The unique ExecID makes settlement idempotent:
 * a duplicated ExecutionReport is recognised and never applied to the portfolio twice.
 */
@Entity
@Table(name = "order_executions",
       uniqueConstraints = @UniqueConstraint(name = "uk_order_executions_exec_id", columnNames = "execId"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String execId;

    @Column(nullable = false)
    private UUID orderId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal price;

    // exchange fee for this fill (FIX Commission); charged to the portfolio with the fill
    @Column(nullable = false, precision = 19, scale = 4)
    @org.hibernate.annotations.ColumnDefault("0")
    @Builder.Default
    private BigDecimal fee = BigDecimal.ZERO;

    // BUY: cash reservation this fill consumes (kept so a retry sends the same amount)
    @Column(precision = 19, scale = 4)
    private BigDecimal releaseCash;

    // false until portfolio-service has applied the fill; retried in the background
    @Column(nullable = false)
    @org.hibernate.annotations.ColumnDefault("true")
    @Builder.Default
    private boolean settled = false;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime executedAt;
}
