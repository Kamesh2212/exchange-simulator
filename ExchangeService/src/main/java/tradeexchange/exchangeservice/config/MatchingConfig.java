package tradeexchange.exchangeservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;

/** The matching engine comes from the matching-core library; this wires it as Spring beans. */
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

    @Bean
    public MatchingEngine matchingEngine(OrderBookManager books, SequenceNumberGenerator sequences) {
        return new MatchingEngine(books, sequences);
    }
}
