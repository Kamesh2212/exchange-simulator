package banking.orderservice.repository;

import banking.orderservice.entity.Order;
import banking.orderservice.entity.enums.OrderStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    Page<Order> findByUserId(UUID userId, Pageable pageable);
    List<Order> findByUserIdAndStatus(UUID userId, OrderStatus status);
}