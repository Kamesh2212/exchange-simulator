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
}