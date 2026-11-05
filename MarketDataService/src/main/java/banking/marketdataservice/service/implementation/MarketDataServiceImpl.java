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
import java.math.RoundingMode;
import java.time.LocalDate;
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

    // "trades": prices come only from exchange trades (simulated market running)
    // "mock":   the old random-walk generator, for running without the simulator
    @Value("${market.price.source:trades}")
    private String priceSource;

    private static final String PRICE_KEY_PREFIX = "price:";

    @Override
    public PriceResponse getCurrentPrice(String symbol) {
        String key = PRICE_KEY_PREFIX + symbol.toUpperCase();

        PriceResponse cached = redisTemplate.opsForValue().get(key);
        if (cached != null) {
            return cached;
        }

        if (tradesMode()) {
            // no trade yet: quote the reference price, unchanged — never invent movement
            return mockPriceGenerator.referencePrice(symbol.toUpperCase());
        }

        // mock mode: generate a fresh random-walk price and cache it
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
    /**
     * A trade printed on the exchange. In trades mode this IS the price: the last trade,
     * with the session's open (first trade), running high/low and cumulative volume.
     */
    @Override
    public void onTradeExecuted(String symbol, BigDecimal executionPrice, BigDecimal quantity) {
        String upperSymbol = symbol.toUpperCase();
        String key = PRICE_KEY_PREFIX + upperSymbol;
        long qty = quantity == null ? 0L : quantity.longValue();

        mockPriceGenerator.seedPrice(upperSymbol, executionPrice);

        PriceResponse previous = redisTemplate.opsForValue().get(key);
        boolean sameSession = previous != null && previous.getUpdatedAt() != null
                && previous.getUpdatedAt().toLocalDate().equals(LocalDate.now())
                && previous.getVolume() != null;

        BigDecimal open = sameSession ? previous.getOpen() : executionPrice;
        BigDecimal high = sameSession ? previous.getHigh().max(executionPrice) : executionPrice;
        BigDecimal low = sameSession ? previous.getLow().min(executionPrice) : executionPrice;
        long volume = (sameSession ? previous.getVolume() : 0L) + qty;
        BigDecimal change = open.signum() == 0 ? BigDecimal.ZERO
                : executionPrice.subtract(open).multiply(BigDecimal.valueOf(100))
                        .divide(open, 4, RoundingMode.HALF_UP);

        PriceResponse price = PriceResponse.builder()
                .symbol(upperSymbol)
                .price(executionPrice)
                .open(open)
                .high(high)
                .low(low)
                .volume(volume)
                .changePercent(change)
                .updatedAt(LocalDateTime.now())
                .build();

        if (tradesMode()) {
            redisTemplate.opsForValue().set(key, price);   // last trade stays the price until the next one
        } else {
            redisTemplate.opsForValue().set(key, price, Duration.ofSeconds(ttlSeconds));
        }

        priceHistoryRepository.save(PriceHistory.builder()
                .symbol(upperSymbol)
                .price(executionPrice)
                .open(open)
                .high(high)
                .low(low)
                .volume(qty)
                .timestamp(LocalDateTime.now())
                .build());
    }

    private boolean tradesMode() {
        return "trades".equalsIgnoreCase(priceSource);
    }
}