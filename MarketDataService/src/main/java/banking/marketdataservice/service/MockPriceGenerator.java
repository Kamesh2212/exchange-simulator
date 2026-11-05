package banking.marketdataservice.service;

import banking.marketdataservice.dto.response.PriceResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class MockPriceGenerator {

    private final Random random = new Random();

    private final Map<String, BigDecimal> basePrices = new ConcurrentHashMap<>(Map.of(
            "AAPL",  new BigDecimal("189.50"),
            "TSLA",  new BigDecimal("245.30"),
            "GOOGL", new BigDecimal("175.80"),
            "MSFT",  new BigDecimal("415.20"),
            "AMZN",  new BigDecimal("198.60"),
            "BTC",   new BigDecimal("67500.00"),
            "ETH",   new BigDecimal("3520.00")
    ));

    public PriceResponse generatePrice(String symbol) {
        BigDecimal base = basePrices.computeIfAbsent(symbol, k -> {
            log.warn("Symbol {} not seeded — using default price 100.00", k);
            return new BigDecimal("100.00");
        });

        double changePercent = (random.nextDouble() * 3.0) - 1.5;
        BigDecimal change = base.multiply(BigDecimal.valueOf(changePercent / 100));
        BigDecimal price = base.add(change).setScale(2, RoundingMode.HALF_UP);

        basePrices.put(symbol, price);

        BigDecimal high = price.add(price.multiply(new BigDecimal("0.005"))).setScale(2, RoundingMode.HALF_UP);
        BigDecimal low  = price.subtract(price.multiply(new BigDecimal("0.005"))).setScale(2, RoundingMode.HALF_UP);
        BigDecimal open = base.setScale(2, RoundingMode.HALF_UP);
        long volume     = 1000L + (long)(random.nextDouble() * 999000);

        return PriceResponse.builder()
                .symbol(symbol)
                .price(price)
                .open(open)
                .high(high)
                .low(low)
                .volume(volume)
                .changePercent(BigDecimal.valueOf(changePercent).setScale(4, RoundingMode.HALF_UP))
                .updatedAt(LocalDateTime.now())
                .build();
    }

    /** The current base price as a quote with no movement (used before any trade has printed). */
    public PriceResponse referencePrice(String symbol) {
        BigDecimal base = basePrices.computeIfAbsent(symbol, k -> new BigDecimal("100.00"))
                .setScale(2, RoundingMode.HALF_UP);
        return PriceResponse.builder()
                .symbol(symbol)
                .price(base)
                .open(base)
                .high(base)
                .low(base)
                .volume(0L)
                .changePercent(BigDecimal.ZERO)
                .updatedAt(LocalDateTime.now())
                .build();
    }

    public void seedPrice(String symbol, BigDecimal referencePrice) {
        basePrices.put(symbol.toUpperCase(), referencePrice);
    }

    public Set<String> getTrackedSymbols() {
        return basePrices.keySet();
    }
}