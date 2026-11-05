package banking.instrumentservice.repository;

import banking.instrumentservice.entity.Instrument;
import banking.instrumentservice.entity.enums.InstrumentType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface InstrumentRepository extends JpaRepository<Instrument, UUID> {
    Optional<Instrument> findBySymbol(String symbol);
    boolean existsBySymbol(String symbol);
    Page<Instrument> findByActive(boolean active, Pageable pageable);
    Page<Instrument> findByInstrumentTypeAndActive(InstrumentType type, boolean active, Pageable pageable);
}