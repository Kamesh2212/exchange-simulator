package tradeexchange.exchangeservice.kafka;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.domain.Trade;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class TradePublisher {

    private static final String TOPIC = "trades.executed";

    private final KafkaTemplate<String, TradeEvent> kafkaTemplate;

    public void publish(List<Trade> trades) {
        trades.forEach(this::publish);
    }

    public void publish(Trade trade) {
        TradeEvent event = TradeEvent.builder()
                .tradeId(trade.getTradeId())
                .instrumentId(trade.getInstrumentId())
                .executionPrice(trade.getExecutionPrice())
                .quantity(trade.getQuantity())
                .aggressorSide(trade.getAggressorSide())
                .takerOrderId(trade.getTakerOrderId())
                .makerOrderId(trade.getMakerOrderId())
                .executedAt(trade.getExecutedAt())
                .build();

        kafkaTemplate.send(TOPIC, trade.getInstrumentId(), event)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Failed to publish trade {}: {}", trade.getTradeId(), ex.getMessage());
                    } else {
                        log.debug("Published trade {} for {}", trade.getTradeId(), trade.getInstrumentId());
                    }
                });
    }
}