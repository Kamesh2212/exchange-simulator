package banking.orderservice.fix;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import quickfix.*;

import java.io.IOException;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class FixConfig {

    private final FixClient fixClient;

    @Value("${fix.config.path:classpath:fix-client.cfg}")
    private String fixConfigPath;

    @Bean
    public Initiator fixInitiator() throws ConfigError, IOException {
        ClassPathResource resource = new ClassPathResource("fix-client.cfg");
        SessionSettings settings = new SessionSettings(resource.getInputStream());
        MessageStoreFactory storeFactory = new FileStoreFactory(settings);
        LogFactory logFactory = new ScreenLogFactory(settings);
        MessageFactory messageFactory = new DefaultMessageFactory();

        Initiator initiator = new SocketInitiator(
                fixClient, storeFactory, settings, logFactory, messageFactory
        );
        initiator.start();
        return initiator;
    }
}