// client/PortfolioClient.java
package banking.orderservice.client;

import banking.orderservice.dto.external.PortfolioResponse;
import banking.orderservice.dto.external.UpdatePositionRequest;
import banking.orderservice.dto.external.CashRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@FeignClient(name = "portfolio-service")
public interface PortfolioClient {

    @GetMapping("/api/portfolio/{userId}")
    PortfolioResponse getPortfolio(@PathVariable UUID userId);

    @PostMapping("/api/portfolio/{userId}/withdraw")
    PortfolioResponse withdrawCash(@PathVariable UUID userId,
                                   @RequestBody CashRequest request);

    @PostMapping("/api/portfolio/{userId}/deposit")
    PortfolioResponse depositCash(@PathVariable UUID userId,
                                  @RequestBody CashRequest request);

    @PostMapping("/api/portfolio/{userId}/reserve-cash")
    PortfolioResponse reserveCash(@PathVariable UUID userId,
                @org.springframework.web.bind.annotation.RequestHeader("Idempotency-Key") String idempotencyKey, @RequestBody CashRequest request);

    @PostMapping("/api/portfolio/{userId}/release-cash")
    PortfolioResponse releaseCash(@PathVariable UUID userId,
                @org.springframework.web.bind.annotation.RequestHeader("Idempotency-Key") String idempotencyKey, @RequestBody CashRequest request);

    @PostMapping("/api/portfolio/{userId}/reserve-shares")
    PortfolioResponse reserveShares(@PathVariable UUID userId,
                @org.springframework.web.bind.annotation.RequestHeader("Idempotency-Key") String idempotencyKey,
                                    @RequestBody banking.orderservice.dto.external.SharesRequest request);

    @PostMapping("/api/portfolio/{userId}/release-shares")
    PortfolioResponse releaseShares(@PathVariable UUID userId,
                @org.springframework.web.bind.annotation.RequestHeader("Idempotency-Key") String idempotencyKey,
                                    @RequestBody banking.orderservice.dto.external.SharesRequest request);

    @PostMapping("/api/portfolio/{userId}/fills")
    PortfolioResponse applyFill(@PathVariable UUID userId,
                @org.springframework.web.bind.annotation.RequestHeader("Idempotency-Key") String idempotencyKey,
                                @RequestBody banking.orderservice.dto.external.FillRequest request);

    @PostMapping("/api/portfolio/{userId}/update-position")
    PortfolioResponse updatePosition(@PathVariable UUID userId,
                                     @RequestBody UpdatePositionRequest request);
}