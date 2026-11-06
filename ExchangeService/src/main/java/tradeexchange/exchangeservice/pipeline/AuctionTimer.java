package tradeexchange.exchangeservice.pipeline;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Sends a TIMER event through the ring buffer every 250 ms. The matching thread then ends any
 * auction whose time is up — so all book changes, auction uncrosses included, stay on that
 * one thread and in sequence with the orders.
 */
@Configuration
@EnableScheduling
public class AuctionTimer {

    private final OrderEventProducer producer;

    public AuctionTimer(OrderEventProducer producer) {
        this.producer = producer;
    }

    @Scheduled(fixedRateString = "${exchange.session.timer-ms:250}")
    public void tick() {
        producer.publishTimer();
    }
}
