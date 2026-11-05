package banking.marketdataservice.controller;

import banking.marketdataservice.dto.response.PriceHistoryResponse;
import banking.marketdataservice.dto.response.PriceResponse;
import banking.marketdataservice.service.MarketDataService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/market")
@RequiredArgsConstructor
public class MarketDataController {

    private final MarketDataService marketDataService;

    @GetMapping("/price/{symbol}")
    public ResponseEntity<PriceResponse> getCurrentPrice(@PathVariable String symbol) {
        return ResponseEntity.ok(marketDataService.getCurrentPrice(symbol));
    }

    @GetMapping("/prices")
    public ResponseEntity<List<PriceResponse>> getCurrentPrices(
            @RequestParam List<String> symbols) {
        return ResponseEntity.ok(marketDataService.getCurrentPrices(symbols));
    }

    @GetMapping("/price/{symbol}/history")
    public ResponseEntity<Page<PriceHistoryResponse>> getPriceHistory(
            @PathVariable String symbol,
            @PageableDefault(size = 50, sort = "timestamp") Pageable pageable) {
        return ResponseEntity.ok(marketDataService.getPriceHistory(symbol, pageable));
    }
}