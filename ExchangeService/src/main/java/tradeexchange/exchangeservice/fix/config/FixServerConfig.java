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

    public FixServerConfig(FixOrderGateway fixOrderGateway) {
        this.fixOrderGateway = fixOrderGateway;
    }

    @Bean
    public Acceptor fixAcceptor() throws ConfigError, IOException {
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