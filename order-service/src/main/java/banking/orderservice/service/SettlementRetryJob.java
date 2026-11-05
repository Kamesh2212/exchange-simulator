package banking.orderservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every few seconds, settles fills / returns reservations that failed the first time. */
@Slf4j
@Component
@RequiredArgsConstructor
public class SettlementRetryJob {

    private final OrderSettlementService settlement;

    @Scheduled(fixedDelayString = "${settlement.retry-interval-ms:5000}", initialDelay = 10_000)
    public void run() {
        try {
            settlement.retryPending();
        } catch (Exception e) {
            log.warn("Settlement retry pass failed: {}", e.getMessage());
        }
    }
}
