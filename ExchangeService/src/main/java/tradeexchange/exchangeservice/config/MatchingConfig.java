package tradeexchange.exchangeservice.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.rules.MarketRules;
import tradeexchange.exchangeservice.rules.SessionRules;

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

    /**
     * Opening auction and circuit breakers (exchange.session.* in the config repo). Defaults match
     * {@link SessionRules#DEFAULT}; 0 seconds of opening auction starts trading at once, and a
     * breaker move of 0 switches circuit breakers off.
     */
    @Bean
    public SessionRules sessionRules(
            @Value("${exchange.session.opening-auction-seconds:30}") long openingAuctionSeconds,
            @Value("${exchange.session.breaker-move:0.05}") BigDecimal breakerMove,
            @Value("${exchange.session.breaker-window-seconds:60}") long breakerWindowSeconds,
            @Value("${exchange.session.halt-seconds:120}") long haltSeconds) {
        SessionRules session = new SessionRules(openingAuctionSeconds * 1000, breakerMove,
                breakerWindowSeconds * 1000, haltSeconds * 1000);
        log.info("Session rules: {}", session);
        return session;
    }

    @Bean
    public MatchingEngine matchingEngine(OrderBookManager books, SequenceNumberGenerator sequences,
                                         MarketRules rules, SessionRules session) {
        return new MatchingEngine(books, sequences, rules, session, System::currentTimeMillis);
    }

    private static BigDecimal off(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }
}
