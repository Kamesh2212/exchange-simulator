package tradeexchange.exchangeservice.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import tradeexchange.exchangeservice.persistence.entity.TradeEntity;

import java.time.Instant;
import java.util.List;

@Repository
public interface TradeRepository extends JpaRepository<TradeEntity, String> {

    List<TradeEntity> findByInstrumentId(String instrumentId);

    @org.springframework.data.jpa.repository.Query("select coalesce(max(t.sequenceNumber), 0) from TradeEntity t")
    long maxSequenceNumber();

    List<TradeEntity> findByTakerClientIdOrMakerClientId(
            String takerClientId, String makerClientId);

    List<TradeEntity> findByInstrumentIdAndExecutedAtBetween(
            String instrumentId, Instant from, Instant to);
}