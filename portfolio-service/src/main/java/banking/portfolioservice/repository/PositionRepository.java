package banking.portfolioservice.repository;

import banking.portfolioservice.entity.Position;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PositionRepository extends JpaRepository<Position, UUID> {
    List<Position> findByPortfolioId(UUID portfolioId);
    Optional<Position> findByPortfolioIdAndSymbol(UUID portfolioId, String symbol);
    boolean existsByPortfolioIdAndSymbol(UUID portfolioId, String symbol);
}