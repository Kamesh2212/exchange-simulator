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

    List<Order> findByStatusInAndCreatedAtBefore(java.util.Collection<OrderStatus> statuses, java.time.LocalDateTime before);

    List<Order> findTop100ByReservationReleasedTrueAndReservationReturnedFalse();

    // serialises REST cancels and FIX execution reports touching the same order
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select o from Order o where o.id = :id")
    java.util.Optional<Order> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") UUID id);
    List<Order> findByUserIdAndStatus(UUID userId, OrderStatus status);
}