package banking.instrumentservice.entity;

import banking.instrumentservice.entity.enums.InstrumentType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "instruments")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Instrument {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true)
    private String symbol;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private InstrumentType instrumentType;

    @Column(nullable = false)
    private String exchange;

    @Column(nullable = false)
    @Builder.Default
    private String currency = "GBP";

    @Column(nullable = false)
    @Builder.Default
    private BigDecimal lotSize = BigDecimal.ONE;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(precision = 19, scale = 8)
    private BigDecimal referencePrice;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}