package tradeexchange.exchangeservice.domain;

import org.springframework.stereotype.Component;

import java.time.Instant;


@Component
public class ExchangeClock {

    // monotonic — for latency measurement / ordering within this JVM, not wall-clock time
    public long nanoTime() {
        return System.nanoTime();
    }

    public long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    public long epochNano() {
        Instant now = Instant.now();
        return (now.getEpochSecond() * 1_000_000_000L) + now.getNano();
    }
}