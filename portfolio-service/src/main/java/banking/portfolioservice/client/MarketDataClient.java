package banking.portfolioservice.client;

import banking.portfolioservice.dto.response.PriceResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "market-data-service")
public interface MarketDataClient {

    @GetMapping("/api/market/price/{symbol}")
    PriceResponse getPrice(@PathVariable String symbol);
}