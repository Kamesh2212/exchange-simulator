package tradeexchange.exchangeservice.domain;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class SequenceNumberGenerator {

    private final AtomicLong orderSequence = new AtomicLong(0);
    private final AtomicLong tradeSequence = new AtomicLong(0);

    public long nextOrderSequence() {
        return orderSequence.incrementAndGet();
    }

    public long nextTradeSequence() {
        return tradeSequence.incrementAndGet();
    }
}