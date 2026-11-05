// client/MarketDataClient.java
package banking.orderservice.client;

import banking.orderservice.dto.external.PriceResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "market-data-service")
public interface MarketDataClient {

    @GetMapping("/api/market/price/{symbol}")
    PriceResponse getPrice(@PathVariable String symbol);
}