package tradeexchange.exchangeservice.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import tradeexchange.exchangeservice.persistence.entity.OrderAuditEntity;

import java.util.List;

@Repository
public interface OrderAuditRepository extends JpaRepository<OrderAuditEntity, String> {

    List<OrderAuditEntity> findByOrderId(String orderId);

    List<OrderAuditEntity> findByClientId(String clientId);

    List<OrderAuditEntity> findByInstrumentId(String instrumentId);
}