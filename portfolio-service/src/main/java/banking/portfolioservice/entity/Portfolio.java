package banking.portfolioservice.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "portfolios")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Portfolio {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true)
    private UUID userId;

    @Column(nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal cashBalance = BigDecimal.ZERO;

    // cash earmarked for open BUY orders; available = cashBalance - reservedCash
    @Column(nullable = false, precision = 19, scale = 4)
    @ColumnDefault("0")
    @Builder.Default
    private BigDecimal reservedCash = BigDecimal.ZERO;

    // profit/loss locked in by closing (selling) positions
    @Column(nullable = false, precision = 19, scale = 4)
    @ColumnDefault("0")
    @Builder.Default
    private BigDecimal realizedPnl = BigDecimal.ZERO;

    // total exchange fees paid (already included in cashBalance and realizedPnl)
    @Column(nullable = false, precision = 19, scale = 4)
    @ColumnDefault("0")
    @Builder.Default
    private BigDecimal feesPaid = BigDecimal.ZERO;

    @Column(nullable = false)
    @Builder.Default
    private String currency = "GBP";

    @OneToMany(mappedBy = "portfolio", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @Builder.Default
    private List<Position> positions = new ArrayList<>();

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    @Version
    private Long version;
}