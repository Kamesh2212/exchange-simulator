package tradeexchange.simulator.engine;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tradeexchange.simulator.config.SimulatorProperties;

import java.util.Map;

/**
 * On startup: make sure every simulated instrument exists in instrument-service (so users
 * can trade it through order-service), then start the market once the FIX session is up.
 * Runs in the background so the service starts even while its dependencies are coming up.
 */
@Slf4j
@Component
public class SimulatorBootstrap {

    private final SimulatorProperties props;
    private final SimulationEngine engine;
    private final OrderGateway gateway;

    public SimulatorBootstrap(SimulatorProperties props, SimulationEngine engine, OrderGateway gateway) {
        this.props = props;
        this.engine = engine;
        this.gateway = gateway;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        Thread t = new Thread(this::bootstrap, "simulator-bootstrap");
        t.setDaemon(true);
        t.start();
    }

    private void bootstrap() {
        RestClient http = RestClient.create(props.instrumentServiceUrl());
        for (var inst : props.instruments()) {
            ensureInstrument(http, inst);
        }
        if (!props.autoStart()) {
            log.info("simulator.auto-start=false — POST /api/simulator/start to begin");
            return;
        }
        while (!gateway.isConnected()) {
            sleep(1000);
        }
        engine.start();
    }

    private void ensureInstrument(RestClient http, SimulatorProperties.Instrument inst) {
        for (int attempt = 1; attempt <= 30; attempt++) {
            try {
                http.get().uri("/api/instruments/symbol/{s}", inst.symbol()).retrieve().toBodilessEntity();
                log.info("Instrument {} already listed", inst.symbol());
                return;
            } catch (HttpClientErrorException.NotFound e) {
                try {
                    http.post().uri("/api/instruments").contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("symbol", inst.symbol(), "name", inst.name(),
                                    "instrumentType", "STOCK", "exchange", "LSE", "currency", "GBP"))
                            .retrieve().toBodilessEntity();
                    log.info("Listed instrument {}", inst.symbol());
                    return;
                } catch (Exception ex) {
                    log.warn("Could not list {}: {}", inst.symbol(), ex.getMessage());
                }
            } catch (Exception e) {
                log.info("instrument-service not reachable yet ({}), retrying...", e.getMessage());
            }
            sleep(2000);
        }
        log.warn("Gave up listing {} — users won't be able to trade it via order-service", inst.symbol());
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
