package banking.marketdataservice.event;

import banking.marketdataservice.service.MarketDataService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class TradeEventConsumer {

    private final MarketDataService marketDataService;

    @KafkaListener(topics = "trades.executed", groupId = "market-data-service")
    public void onTradeExecuted(banking.marketdataservice.kafka.TradeEvent event) {
        try {
            marketDataService.onTradeExecuted(event.getInstrumentId(), event.getExecutionPrice(), event.getQuantity());
        } catch (Exception e) {
            log.error("Failed to process trade event for {}: {}", event.getInstrumentId(), e.getMessage());
        }
    }
}