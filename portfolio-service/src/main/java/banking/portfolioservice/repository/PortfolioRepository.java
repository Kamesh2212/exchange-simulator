package banking.portfolioservice.repository;

import banking.portfolioservice.entity.Portfolio;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PortfolioRepository extends JpaRepository<Portfolio, UUID> {
    Optional<Portfolio> findByUserId(UUID userId);

    // SELECT ... FOR UPDATE — every balance mutation goes through this lock
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select p from Portfolio p where p.userId = :userId")
    Optional<Portfolio> findByUserIdForUpdate(@org.springframework.data.repository.query.Param("userId") UUID userId);
    boolean existsByUserId(UUID userId);
}