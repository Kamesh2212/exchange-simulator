package banking.marketdataservice.repository;

import banking.marketdataservice.entity.PriceHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface PriceHistoryRepository extends JpaRepository<PriceHistory, UUID> {
    List<PriceHistory> findBySymbolOrderByTimestampDesc(String symbol);
    Page<PriceHistory> findBySymbol(String symbol, Pageable pageable);
    List<PriceHistory> findBySymbolAndTimestampBetweenOrderByTimestampAsc(
        String symbol, LocalDateTime from, LocalDateTime to
    );
}