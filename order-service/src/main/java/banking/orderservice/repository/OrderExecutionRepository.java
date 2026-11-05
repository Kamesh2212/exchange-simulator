package banking.orderservice.repository;

import banking.orderservice.entity.OrderExecution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderExecutionRepository extends JpaRepository<OrderExecution, UUID> {
    boolean existsByExecId(String execId);
    List<OrderExecution> findByOrderIdOrderByExecutedAtAsc(UUID orderId);

    List<OrderExecution> findTop100BySettledFalseOrderByExecutedAtAsc();

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update OrderExecution e set e.settled = true where e.execId = :execId")
    int markSettled(@org.springframework.data.repository.query.Param("execId") String execId);
}
