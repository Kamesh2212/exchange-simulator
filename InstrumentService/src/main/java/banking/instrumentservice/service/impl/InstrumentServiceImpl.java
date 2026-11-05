package banking.instrumentservice.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import banking.instrumentservice.dto.request.InstrumentRequest;
import banking.instrumentservice.dto.response.InstrumentResponse;
import banking.instrumentservice.entity.Instrument;
import banking.instrumentservice.entity.enums.InstrumentType;
import banking.instrumentservice.exception.DuplicateResourceException;
import banking.instrumentservice.exception.ResourceNotFoundException;
import banking.instrumentservice.mapper.InstrumentMapper;
import banking.instrumentservice.repository.InstrumentRepository;
import banking.instrumentservice.service.InstrumentService;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InstrumentServiceImpl implements InstrumentService {

    private final InstrumentRepository instrumentRepository;
    private final InstrumentMapper instrumentMapper;

    @Override
    public InstrumentResponse createInstrument(InstrumentRequest request) {
        if (instrumentRepository.existsBySymbol(request.getSymbol().toUpperCase())) {
            throw new DuplicateResourceException(
                "Instrument already exists with symbol: " + request.getSymbol()
            );
        }

        Instrument instrument = instrumentMapper.toEntity(request);
        instrument.setSymbol(request.getSymbol().toUpperCase());  // always uppercase
        instrument.setActive(true);

        return instrumentMapper.toResponse(instrumentRepository.save(instrument));
    }

    @Override
    public InstrumentResponse getById(UUID id) {
        return instrumentMapper.toResponse(findById(id));
    }

    @Override
    public InstrumentResponse getBySymbol(String symbol) {
        return instrumentRepository.findBySymbol(symbol.toUpperCase())
                .map(instrumentMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException(
                    "Instrument not found with symbol: " + symbol
                ));
    }

    @Override
    public Page<InstrumentResponse> getAll(Boolean active, InstrumentType type, Pageable pageable) {
        if (type != null && active != null) {
            return instrumentRepository
                .findByInstrumentTypeAndActive(type, active, pageable)
                .map(instrumentMapper::toResponse);
        }
        if (active != null) {
            return instrumentRepository
                .findByActive(active, pageable)
                .map(instrumentMapper::toResponse);
        }
        return instrumentRepository.findAll(pageable)
                .map(instrumentMapper::toResponse);
    }

    @Override
    public InstrumentResponse updateInstrument(UUID id, InstrumentRequest request) {
        Instrument instrument = findById(id);
        instrumentMapper.updateFromRequest(request, instrument);
        return instrumentMapper.toResponse(instrumentRepository.save(instrument));
    }

    @Override
    public void setStatus(UUID id, boolean active) {
        Instrument instrument = findById(id);
        instrument.setActive(active);
        instrumentRepository.save(instrument);
    }

    private Instrument findById(UUID id) {
        Instrument instrument = instrumentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Instrument not found with id: " + id
                ));
        System.out.println("active flag for " + id + " : " + instrument.isActive());
        return instrument;
    }

}