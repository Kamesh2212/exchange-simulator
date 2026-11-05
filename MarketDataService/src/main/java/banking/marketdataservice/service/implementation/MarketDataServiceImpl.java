package banking.marketdataservice.service.implementation;

import banking.marketdataservice.dto.response.PriceHistoryResponse;
import banking.marketdataservice.dto.response.PriceResponse;
import banking.marketdataservice.entity.PriceHistory;
import banking.marketdataservice.exception.ResourceNotFoundException;
import banking.marketdataservice.repository.PriceHistoryRepository;
import banking.marketdataservice.service.MarketDataService;
import banking.marketdataservice.service.MockPriceGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MarketDataServiceImpl implements MarketDataService {

    private final RedisTemplate<String, PriceResponse> redisTemplate;
    private final PriceHistoryRepository priceHistoryRepository;
    private final MockPriceGenerator mockPriceGenerator;

    @Value("${market.price.ttl-seconds:30}")
    private long ttlSeconds;

    private static final String PRICE_KEY_PREFIX = "price:";

    @Override
    public PriceResponse getCurrentPrice(String symbol) {
        String key = PRICE_KEY_PREFIX + symbol.toUpperCase();

        // try Redis first
        PriceResponse cached = redisTemplate.opsForValue().get(key);
        if (cached != null) {
            return cached;
        }

        // not in cache — generate fresh price and cache it
        PriceResponse price = mockPriceGenerator.generatePrice(symbol.toUpperCase());
        redisTemplate.opsForValue().set(key, price, Duration.ofSeconds(ttlSeconds));
        return price;
    }

    @Override
    public List<PriceResponse> getCurrentPrices(List<String> symbols) {
        return symbols.stream()
                .map(s -> getCurrentPrice(s.toUpperCase()))
                .toList();
    }

    @Override
    public Page<PriceHistoryResponse> getPriceHistory(String symbol, Pageable pageable) {
        return priceHistoryRepository
                .findBySymbol(symbol.toUpperCase(), pageable)
                .map(this::toHistoryResponse);
    }

    @Override
    public void refreshPrice(String symbol) {
        String upperSymbol = symbol.toUpperCase();
        PriceResponse price = mockPriceGenerator.generatePrice(upperSymbol);

        // update Redis
        String key = PRICE_KEY_PREFIX + upperSymbol;
        redisTemplate.opsForValue().set(key, price, Duration.ofSeconds(ttlSeconds));

        // persist to price history
        priceHistoryRepository.save(PriceHistory.builder()
                .symbol(upperSymbol)
                .price(price.getPrice())
                .open(price.getOpen())
                .high(price.getHigh())
                .low(price.getLow())
                .volume(price.getVolume())
                .timestamp(price.getUpdatedAt())
                .build());
    }

    private PriceHistoryResponse toHistoryResponse(PriceHistory entity) {
        return PriceHistoryResponse.builder()
                .id(entity.getId())
                .symbol(entity.getSymbol())
                .price(entity.getPrice())
                .open(entity.getOpen())
                .high(entity.getHigh())
                .low(entity.getLow())
                .volume(entity.getVolume())
                .timestamp(entity.getTimestamp())
                .build();
    }
    @Override
    public void onTradeExecuted(String symbol, BigDecimal executionPrice) {
        String upperSymbol = symbol.toUpperCase();

        // update MockPriceGenerator base so next mock tick starts from real price
        mockPriceGenerator.seedPrice(upperSymbol, executionPrice);

        // build a price response from the real trade
        PriceResponse price = PriceResponse.builder()
                .symbol(upperSymbol)
                .price(executionPrice)
                .open(executionPrice)
                .high(executionPrice)
                .low(executionPrice)
                .volume(0L)
                .changePercent(BigDecimal.ZERO)
                .updatedAt(LocalDateTime.now())
                .build();

        // update Redis immediately
        String key = PRICE_KEY_PREFIX + upperSymbol;
        redisTemplate.opsForValue().set(key, price, Duration.ofSeconds(ttlSeconds));

        // persist to history
        priceHistoryRepository.save(PriceHistory.builder()
                .symbol(upperSymbol)
                .price(executionPrice)
                .open(executionPrice)
                .high(executionPrice)
                .low(executionPrice)
                .volume(0L)
                .timestamp(LocalDateTime.now())
                .build());
    }
}