package tradeexchange.exchangeservice.persistence;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.persistence.entity.OrderAuditEntity;
import tradeexchange.exchangeservice.persistence.repository.OrderAuditRepository;

import java.time.Instant;

@Component
public class OrderAuditHandler {

    private final OrderAuditRepository auditRepository;

    public OrderAuditHandler(OrderAuditRepository auditRepository) {
        this.auditRepository = auditRepository;
    }

    @Async("persistenceExecutor")
    public void audit(MatchResult result) {
        try {
            OrderAuditEntity entity = mapToEntity(result);
            auditRepository.save(entity);
        } catch (Exception e) {
            System.err.println("Failed to audit order: " +
                result.getOrder().getOrderId() + " — " + e.getMessage());
        }
    }

    private OrderAuditEntity mapToEntity(MatchResult result) {
        Order order = result.getOrder();
        OrderAuditEntity entity = new OrderAuditEntity();
        entity.setOrderId(order.getOrderId());
        entity.setClientId(order.getClientId());
        entity.setInstrumentId(order.getInstrumentId());
        entity.setSide(order.getSide());
        entity.setType(order.getType());
        entity.setStatus(result.getFinalStatus());
        entity.setPrice(order.getPrice());
        entity.setQuantity(order.getQuantity());
        entity.setRemainingQty(order.getRemainingQty());
        entity.setRejectReason(result.getRejectReason());
        entity.setSequenceNumber(order.getSequenceNumber());
        entity.setEventAt(Instant.now());
        return entity;
    }
}