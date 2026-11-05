package tradeexchange.exchangeservice.pipeline;

import com.lmax.disruptor.EventHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.domain.Enum.EventType;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.persistence.OrderAuditHandler;
import tradeexchange.exchangeservice.persistence.TradePersistenceHandler;
import tradeexchange.exchangeservice.fix.publisher.MarketDepthPublisher;
import tradeexchange.exchangeservice.fix.publisher.OrderStatusPublisher;
import tradeexchange.exchangeservice.kafka.TradePublisher;

@Slf4j
@Component
public class OrderEventHandler implements EventHandler<OrderEvent> {

    private final MatchingEngine matchingEngine;
    private final OrderStatusPublisher orderStatusPublisher;
    private final TradePublisher tradePublisher;
    private final MarketDepthPublisher marketDepthPublisher;
    private final TradePersistenceHandler tradePersistenceHandler;
    private final OrderAuditHandler orderAuditHandler;


    // sessionId is needed to send FIX replies back to the right broker
    // stored per event — set by FixOrderGateway before publishing
    public OrderEventHandler(MatchingEngine matchingEngine,
                             OrderStatusPublisher orderStatusPublisher,
                             TradePublisher tradePublisher,
                             MarketDepthPublisher marketDepthPublisher,
                             TradePersistenceHandler tradePersistenceHandler,
                             OrderAuditHandler orderAuditHandler) {
        this.matchingEngine = matchingEngine;
        this.orderStatusPublisher = orderStatusPublisher;
        this.tradePublisher = tradePublisher;
        this.marketDepthPublisher = marketDepthPublisher;
        this.tradePersistenceHandler = tradePersistenceHandler;
        this.orderAuditHandler = orderAuditHandler;
    }

    @Override
    public void onEvent(OrderEvent event, long sequence, boolean endOfBatch) {
        try {
            if (event.eventType == EventType.NEW_ORDER) {
                Order order = mapToOrder(event);
                MatchResult result = matchingEngine.process(order);

                orderStatusPublisher.publish(result, event.sessionId);
                orderAuditHandler.audit(result);

                if (result.hasTraded()) {
                    tradePersistenceHandler.persist(result.getTrades());

                    try {
                        tradePublisher.publish(result.getTrades());
                    } catch (Exception e) {
                        log.error("[seq={}] Kafka publish failed — trade persisted but not streamed: {}",
                                sequence, e.getMessage());
                    }

                    try {
                        marketDepthPublisher.publish(
                                matchingEngine.getBook(order.getInstrumentId())
                        );
                    } catch (Exception e) {
                        log.error("[seq={}] Market depth publish failed: {}", sequence, e.getMessage());
                    }
                }
            }

            if (event.eventType == EventType.CANCEL_ORDER) {
                var cancelled = matchingEngine.cancel(event.orderId, event.instrumentId);
                if (cancelled.isPresent()) {
                    orderStatusPublisher.publishCancelled(cancelled.get(), event.instrumentId,
                            event.cancelRequestId, event.sessionId);
                } else {
                    // not in the book: already filled, already cancelled, or unknown
                    orderStatusPublisher.publishCancelReject(event.orderId, event.cancelRequestId,
                            "Order not found in book (already filled or cancelled)", event.sessionId);
                }
            }

        } catch (Exception e) {
            log.error("[seq={}] Unhandled error in OrderEventHandler — event dropped: {}",
                    sequence, e.getMessage(), e);
        } finally {
            event.clear();
        }
    }
    private Order mapToOrder(OrderEvent event) {
        Order order = new Order();
        order.setOrderId(event.orderId);
        order.setClientId(event.clientId);
        order.setInstrumentId(event.instrumentId);
        order.setSide(event.side);
        order.setType(event.type);
        order.setTimeInForce(event.timeInForce);
        order.setPrice(event.price);
        order.setQuantity(event.quantity);
        order.setRemainingQty(event.quantity);
        order.setStopPrice(event.stopPrice);
        return order;
    }
}