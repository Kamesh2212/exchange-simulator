package tradeexchange.exchangeservice.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.rules.MarketRules;

import java.math.BigDecimal;

/** The matching engine comes from the matching-core library; this wires it as Spring beans. */
@Slf4j
@Configuration
public class MatchingConfig {

    @Bean
    public SequenceNumberGenerator sequenceNumberGenerator() {
        return new SequenceNumberGenerator();
    }

    @Bean
    public OrderBookManager orderBookManager() {
        return new OrderBookManager();
    }

    /**
     * The market's trading rules (exchange.rules.* in the config repo). Defaults match
     * {@link MarketRules#DEFAULT}; set a size or band to 0 to switch that rule off.
     */
    @Bean
    public MarketRules marketRules(
            @Value("${exchange.rules.tick-size:0.01}") BigDecimal tickSize,
            @Value("${exchange.rules.lot-size:1}") BigDecimal lotSize,
            @Value("${exchange.rules.price-band:0.10}") BigDecimal priceBand,
            @Value("${exchange.rules.market-protection:0.05}") BigDecimal marketProtection,
            @Value("${exchange.rules.maker-fee-rate:0.0002}") BigDecimal makerFeeRate,
            @Value("${exchange.rules.taker-fee-rate:0.0010}") BigDecimal takerFeeRate) {
        MarketRules rules = new MarketRules(off(tickSize), off(lotSize), off(priceBand), off(marketProtection),
                makerFeeRate, takerFeeRate);
        log.info("Market rules: {}", rules);
        return rules;
    }

    @Bean
    public MatchingEngine matchingEngine(OrderBookManager books, SequenceNumberGenerator sequences,
                                         MarketRules rules) {
        return new MatchingEngine(books, sequences, rules);
    }

    private static BigDecimal off(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }
}
