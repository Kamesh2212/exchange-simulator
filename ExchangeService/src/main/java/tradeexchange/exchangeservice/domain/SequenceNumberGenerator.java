package tradeexchange.exchangeservice.domain;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class SequenceNumberGenerator {

    private final AtomicLong orderSequence = new AtomicLong(0);
    private final AtomicLong tradeSequence = new AtomicLong(0);

    /**
     * Trade sequence numbers are unique in the database, so after a restart numbering must
     * continue from the highest one already stored instead of starting again at 1.
     */
    public void resumeTradeSequenceFrom(long lastUsed) {
        tradeSequence.accumulateAndGet(lastUsed, Math::max);
    }

    public long nextOrderSequence() {
        return orderSequence.incrementAndGet();
    }

    public long nextTradeSequence() {
        return tradeSequence.incrementAndGet();
    }
}