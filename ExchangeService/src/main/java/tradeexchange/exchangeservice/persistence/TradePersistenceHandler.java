package tradeexchange.exchangeservice.persistence;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.persistence.entity.TradeEntity;
import tradeexchange.exchangeservice.persistence.repository.TradeRepository;

import java.time.Instant;
import java.util.List;

@Component
public class TradePersistenceHandler {

    private final TradeRepository tradeRepository;

    public TradePersistenceHandler(TradeRepository tradeRepository) {
        this.tradeRepository = tradeRepository;
    }

    // @Async means this runs on a separate thread pool
    // the matching engine never waits for this to complete
    @Async("persistenceExecutor")
    public void persist(List<Trade> trades) {
        for (Trade trade : trades) {
            persist(trade);
        }
    }

    @Async("persistenceExecutor")
    public void persist(Trade trade) {
        try {
            TradeEntity entity = mapToEntity(trade);
            tradeRepository.save(entity);
        } catch (Exception e) {
            // never let persistence failure propagate back to matching engine
            System.err.println("Failed to persist trade: " + trade.getTradeId() + " — " + e.getMessage());
        }
    }

    private TradeEntity mapToEntity(Trade trade) {
        TradeEntity entity = new TradeEntity();
        entity.setTradeId(trade.getTradeId());
        entity.setInstrumentId(trade.getInstrumentId());
        entity.setTakerOrderId(trade.getTakerOrderId());
        entity.setMakerOrderId(trade.getMakerOrderId());
        entity.setTakerClientId(trade.getTakerClientId());
        entity.setMakerClientId(trade.getMakerClientId());
        entity.setExecutionPrice(trade.getExecutionPrice());
        entity.setQuantity(trade.getQuantity());
        entity.setAggressorSide(trade.getAggressorSide());
        entity.setSequenceNumber(trade.getSequenceNumber());
        entity.setTakerFee(trade.getTaker().fee());
        entity.setMakerFee(trade.getMaker().fee());
        // executedAt is epoch milliseconds (it used to be read as nanoseconds, storing 1970 dates)
        entity.setExecutedAt(Instant.ofEpochMilli(trade.getExecutedAt()));
        return entity;
    }
}