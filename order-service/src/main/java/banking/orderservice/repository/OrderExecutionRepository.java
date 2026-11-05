package banking.orderservice.repository;

import banking.orderservice.entity.OrderExecution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderExecutionRepository extends JpaRepository<OrderExecution, UUID> {
    boolean existsByExecId(String execId);
    List<OrderExecution> findByOrderIdOrderByExecutedAtAsc(UUID orderId);
}
