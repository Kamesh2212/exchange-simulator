package tradeexchange.exchangeservice.pipeline;

import com.lmax.disruptor.RingBuffer;
import org.springframework.stereotype.Component;
import quickfix.SessionID;
import tradeexchange.exchangeservice.domain.ExchangeClock;
import tradeexchange.exchangeservice.gateway.OrderRequest;
import tradeexchange.exchangeservice.domain.Enum.EventType;
@Component
public class OrderEventProducer {

    private final RingBuffer<OrderEvent> ringBuffer;
    private final ExchangeClock clock;

    public OrderEventProducer(RingBuffer<OrderEvent> ringBuffer, ExchangeClock clock) {
        this.ringBuffer = ringBuffer;
        this.clock = clock;
    }

    /** A clock tick for the matching thread, so auctions end on time even when no orders arrive. */
    public void publishTimer() {
        long sequence = ringBuffer.next();
        try {
            OrderEvent event = ringBuffer.get(sequence);
            event.eventType = EventType.TIMER;
            event.timestamp = clock.nanoTime();
        } finally {
            ringBuffer.publish(sequence);
        }
    }

    public void publish(OrderRequest request, EventType eventType, SessionID sessionId) {
        long sequence = ringBuffer.next();
        try {
            OrderEvent event = ringBuffer.get(sequence);
            event.orderId = request.getOrderId();
            event.clientId = request.getClientId();
            event.instrumentId = request.getInstrumentId();
            event.side = request.getSide();
            event.type = request.getType();
            event.timeInForce = request.getTimeInForce();
            event.price = request.getPrice();
            event.quantity = request.getQuantity();
            event.stopPrice = request.getStopPrice();
            event.eventType = eventType;
            event.sessionId = sessionId;
            event.timestamp = clock.nanoTime();
            event.cancelRequestId = request.getCancelRequestId();
        } finally {
            ringBuffer.publish(sequence);
        }
    }
}