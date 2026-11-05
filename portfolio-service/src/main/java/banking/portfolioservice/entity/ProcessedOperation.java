package banking.portfolioservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * An Idempotency-Key that has already been applied. Callers retry money operations
 * (reserve, release, settle a fill) until they succeed; recording the key in the same
 * transaction as the change makes a repeat a harmless no-op.
 */
@Entity
@Table(name = "processed_operations")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ProcessedOperation {

    @Id
    @Column(length = 120)
    private String idempotencyKey;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime processedAt;

    public ProcessedOperation(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }
}
