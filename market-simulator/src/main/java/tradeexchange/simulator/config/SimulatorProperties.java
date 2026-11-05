package tradeexchange.simulator.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.List;

/** Everything tunable about the simulated market — see application.yml. */
@ConfigurationProperties(prefix = "simulator")
public record SimulatorProperties(
        boolean autoStart,
        long tickMs,
        long seed,
        String instrumentServiceUrl,
        Fix fix,
        List<Instrument> instruments,
        News news,
        Agents agents) {

    public record Fix(String host, int port, String senderCompId, String targetCompId) {}

    public record Instrument(String symbol, String name, BigDecimal initialPrice,
                             BigDecimal tickSize, double volatilityPerTick) {}

    public record News(double probabilityPerTick, double maxMovePct) {}

    public record Agents(int marketMakers, int noiseTraders, int momentumTraders,
                         int meanReversionTraders, int informedTraders) {}
}
