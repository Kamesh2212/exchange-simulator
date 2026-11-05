package banking.instrumentservice.service;

import banking.instrumentservice.dto.request.InstrumentRequest;
import banking.instrumentservice.dto.response.InstrumentResponse;
import banking.instrumentservice.entity.enums.InstrumentType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface InstrumentService {
    InstrumentResponse createInstrument(InstrumentRequest request);
    InstrumentResponse getById(UUID id);
    InstrumentResponse getBySymbol(String symbol);
    Page<InstrumentResponse> getAll(Boolean active, InstrumentType type, Pageable pageable);
    InstrumentResponse updateInstrument(UUID id, InstrumentRequest request);
    void setStatus(UUID id, boolean active);
}