package banking.portfolioservice.controller;

import banking.portfolioservice.dto.request.CashRequest;
import banking.portfolioservice.dto.request.CreatePortfolioRequest;
import banking.portfolioservice.dto.request.UpdatePositionRequest;
import banking.portfolioservice.dto.response.PortfolioResponse;
import banking.portfolioservice.service.PortfolioService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/portfolio")
@RequiredArgsConstructor
public class PortfolioController {

    /** Retried money operations carry this header; a repeated key is applied only once. */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final PortfolioService portfolioService;

    @PostMapping
    public ResponseEntity<PortfolioResponse> createPortfolio(
            @Valid @RequestBody CreatePortfolioRequest request) {
        return new ResponseEntity<>(
            portfolioService.createPortfolio(request), HttpStatus.CREATED
        );
    }

    @GetMapping("/{userId}")
    public ResponseEntity<PortfolioResponse> getPortfolio(@PathVariable UUID userId) {
        return ResponseEntity.ok(portfolioService.getPortfolio(userId));
    }

    @PostMapping("/{userId}/deposit")
    public ResponseEntity<PortfolioResponse> deposit(
            @PathVariable UUID userId,
            @Valid @RequestBody CashRequest request) {
        return ResponseEntity.ok(portfolioService.deposit(userId, request));
    }

    @PostMapping("/{userId}/withdraw")
    public ResponseEntity<PortfolioResponse> withdraw(
            @PathVariable UUID userId,
            @Valid @RequestBody CashRequest request) {
        return ResponseEntity.ok(portfolioService.withdraw(userId, request));
    }

    @PostMapping("/{userId}/update-position")
    public ResponseEntity<PortfolioResponse> updatePosition(
            @PathVariable UUID userId,
            @Valid @RequestBody UpdatePositionRequest request) {
        return ResponseEntity.ok(portfolioService.updatePosition(userId, request));
    }

    // ---- used by order-service: reservations for open orders and per-fill settlement ----

    @PostMapping("/{userId}/reserve-cash")
    public ResponseEntity<PortfolioResponse> reserveCash(
            @PathVariable UUID userId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey, @Valid @RequestBody CashRequest request) {
        return ResponseEntity.ok(portfolioService.reserveCash(userId, request, idempotencyKey));
    }

    @PostMapping("/{userId}/release-cash")
    public ResponseEntity<PortfolioResponse> releaseCash(
            @PathVariable UUID userId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey, @Valid @RequestBody CashRequest request) {
        return ResponseEntity.ok(portfolioService.releaseCash(userId, request, idempotencyKey));
    }

    @PostMapping("/{userId}/reserve-shares")
    public ResponseEntity<PortfolioResponse> reserveShares(
            @PathVariable UUID userId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody banking.portfolioservice.dto.request.SharesRequest request) {
        return ResponseEntity.ok(portfolioService.reserveShares(userId, request, idempotencyKey));
    }

    @PostMapping("/{userId}/release-shares")
    public ResponseEntity<PortfolioResponse> releaseShares(
            @PathVariable UUID userId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody banking.portfolioservice.dto.request.SharesRequest request) {
        return ResponseEntity.ok(portfolioService.releaseShares(userId, request, idempotencyKey));
    }

    @PostMapping("/{userId}/fills")
    public ResponseEntity<PortfolioResponse> applyFill(
            @PathVariable UUID userId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody banking.portfolioservice.dto.request.FillRequest request) {
        return ResponseEntity.ok(portfolioService.applyFill(userId, request, idempotencyKey));
    }
}
