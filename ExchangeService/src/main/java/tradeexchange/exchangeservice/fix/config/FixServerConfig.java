package tradeexchange.exchangeservice.fix.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import quickfix.*;
import tradeexchange.exchangeservice.fix.gateway.FixOrderGateway;

import java.io.IOException;

@Configuration
public class FixServerConfig {

    private final FixOrderGateway fixOrderGateway;
    private final tradeexchange.exchangeservice.persistence.repository.TradeRepository tradeRepository;
    private final tradeexchange.exchangeservice.domain.SequenceNumberGenerator sequences;

    public FixServerConfig(FixOrderGateway fixOrderGateway,
                           tradeexchange.exchangeservice.persistence.repository.TradeRepository tradeRepository,
                           tradeexchange.exchangeservice.domain.SequenceNumberGenerator sequences) {
        this.fixOrderGateway = fixOrderGateway;
        this.tradeRepository = tradeRepository;
        this.sequences = sequences;
    }

    @Bean
    public Acceptor fixAcceptor() throws ConfigError, IOException {
        // trade sequence numbers are unique in the database: continue after the last stored one
        // BEFORE accepting brokers, so no trade can be numbered from 1 again after a restart
        long lastTrade = tradeRepository.maxSequenceNumber();
        sequences.resumeTradeSequenceFrom(lastTrade);
        org.slf4j.LoggerFactory.getLogger(FixServerConfig.class)
                .info("Trade sequence resumes after {}", lastTrade);

        ClassPathResource resource = new ClassPathResource("quickfixj-server.cfg");
        SessionSettings settings = new SessionSettings(resource.getInputStream());
        MessageStoreFactory storeFactory = new FileStoreFactory(settings);
        LogFactory logFactory = new ScreenLogFactory(settings);
        MessageFactory messageFactory = new DefaultMessageFactory();

        Acceptor acceptor = new SocketAcceptor(
                fixOrderGateway, storeFactory, settings, logFactory, messageFactory
        );
        acceptor.start();
        return acceptor;
    }
}