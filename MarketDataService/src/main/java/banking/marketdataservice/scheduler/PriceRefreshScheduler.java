package banking.marketdataservice.scheduler;

import banking.marketdataservice.service.MarketDataService;
import banking.marketdataservice.service.MockPriceGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
// random-walk prices only in mock mode; in trades mode prices come from the exchange
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "market.price.source", havingValue = "mock")
@EnableScheduling
@RequiredArgsConstructor
public class PriceRefreshScheduler {

    private final MarketDataService marketDataService;
    private final MockPriceGenerator mockPriceGenerator;

    @Scheduled(fixedRateString = "${market.price.refresh-rate-ms:60000}")
    public void refreshAllPrices() {
        mockPriceGenerator.getTrackedSymbols().forEach(symbol -> {
            try {
                marketDataService.refreshPrice(symbol);
                log.info("Refreshed price for {}", symbol);
            } catch (Exception e) {
                log.error("Failed to refresh price for {}: {}", symbol, e.getMessage(), e);
            }
        });
    }
}