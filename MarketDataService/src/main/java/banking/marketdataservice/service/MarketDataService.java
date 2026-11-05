package banking.marketdataservice.service;

import banking.marketdataservice.dto.response.PriceResponse;
import banking.marketdataservice.dto.response.PriceHistoryResponse;
import banking.marketdataservice.entity.PriceHistory;
import banking.marketdataservice.repository.PriceHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

public interface MarketDataService {
    PriceResponse getCurrentPrice(String symbol);
    List<PriceResponse> getCurrentPrices(List<String> symbols);
    Page<PriceHistoryResponse> getPriceHistory(String symbol, Pageable pageable);
    void refreshPrice(String symbol);
    void onTradeExecuted(String symbol, BigDecimal executionPrice, BigDecimal quantity);
}