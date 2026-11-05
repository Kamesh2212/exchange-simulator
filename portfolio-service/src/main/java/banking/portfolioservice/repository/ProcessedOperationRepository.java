package banking.portfolioservice.repository;

import banking.portfolioservice.entity.ProcessedOperation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedOperationRepository extends JpaRepository<ProcessedOperation, String> {
}
