package banking.instrumentservice.controller;

import banking.instrumentservice.dto.response.InstrumentResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import banking.instrumentservice.dto.request.InstrumentRequest;
import banking.instrumentservice.dto.response.InstrumentResponse;
import banking.instrumentservice.entity.enums.InstrumentType;
import banking.instrumentservice.service.InstrumentService;

import java.util.UUID;

@RestController
@RequestMapping("/api/instruments")
@RequiredArgsConstructor
public class InstrumentController {

    private final InstrumentService instrumentService;

    @PostMapping
    public ResponseEntity<InstrumentResponse> create(
            @Valid @RequestBody InstrumentRequest request) {
        return new ResponseEntity<>(instrumentService.createInstrument(request), HttpStatus.CREATED);
    }

    @GetMapping("/{id}")
    public ResponseEntity<InstrumentResponse> getById(@PathVariable UUID id) {
        InstrumentResponse response = instrumentService.getById(id);
        System.out.println("active flag in response for " + id + " : " + response.isActive());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/symbol/{symbol}")
    public ResponseEntity<InstrumentResponse> getBySymbol(@PathVariable String symbol) {
        return ResponseEntity.ok(instrumentService.getBySymbol(symbol));
    }

    @GetMapping
    public ResponseEntity<Page<InstrumentResponse>> getAll(
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) InstrumentType type,
            @PageableDefault(size = 20, sort = "symbol") Pageable pageable) {
        return ResponseEntity.ok(instrumentService.getAll(active, type, pageable));
    }

    @PutMapping("/{id}")
    public ResponseEntity<InstrumentResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody InstrumentRequest request) {
        return ResponseEntity.ok(instrumentService.updateInstrument(id, request));
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<Void> setStatus(
            @PathVariable UUID id,
            @RequestParam boolean active) {
        instrumentService.setStatus(id, active);
        return ResponseEntity.noContent().build();
    }
}