package tradeexchange.simulator.backtest;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tradeexchange.exchangeservice.rules.MarketRules;
import tradeexchange.exchangeservice.rules.SessionRules;
import tradeexchange.simulator.config.SimulatorProperties;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** Keeps the running backtests (in memory, bounded, idle ones expire). */
@Slf4j
@Service
public class BacktestService {

    static final int MAX_SESSIONS = 8;
    static final int MAX_TICKS = 400_000;          // ~28 simulated hours at 250 ms
    static final long IDLE_EXPIRY_MS = 15 * 60_000;

    /** @param fees false runs the market without exchange fees (to compare with fee-free results) */
    public record CreateRequest(Integer ticks, Integer warmupTicks, Long seed, Double startingCash, Boolean fees) {}

    static final MarketRules NO_FEES = new MarketRules(MarketRules.DEFAULT.tickSize(), MarketRules.DEFAULT.lotSize(),
            MarketRules.DEFAULT.priceBand(), MarketRules.DEFAULT.marketProtection(), null, null);

    private final SimulatorProperties props;
    private final Map<String, BacktestSession> sessions = new ConcurrentHashMap<>();

    public BacktestService(SimulatorProperties props) {
        this.props = props;
    }

    public BacktestSession create(CreateRequest req) {
        expireIdle();
        if (sessions.size() >= MAX_SESSIONS) {
            throw new IllegalStateException("Too many backtests running (" + MAX_SESSIONS + "); delete or finish one first");
        }
        int ticks = req.ticks() == null ? 14_400 : req.ticks();   // default: one simulated hour
        int warmup = req.warmupTicks() == null ? 240 : req.warmupTicks();
        double cash = req.startingCash() == null ? 100_000 : req.startingCash();
        if (ticks < 1 || ticks > MAX_TICKS) throw new IllegalArgumentException("ticks must be 1.." + MAX_TICKS);
        if (warmup < 0 || warmup > 10_000) throw new IllegalArgumentException("warmupTicks must be 0..10000");
        if (!(cash > 0) || cash > 1e9) throw new IllegalArgumentException("startingCash must be > 0");
        long seed = req.seed() != null ? req.seed() : ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);

        String id = UUID.randomUUID().toString();
        MarketRules rules = Boolean.FALSE.equals(req.fees()) ? NO_FEES : MarketRules.DEFAULT;
        BacktestSession s = new BacktestSession(id, props, seed, ticks, warmup, cash, rules, SessionRules.DEFAULT);
        sessions.put(id, s);
        log.info("Backtest {} created: {} ticks, seed {}", id, ticks, seed);
        return s;
    }

    public BacktestSession get(String id) {
        BacktestSession s = sessions.get(id);
        if (s == null) throw new NoSuchElementException("No backtest " + id + " (finished ones expire after 15 idle minutes)");
        return s;
    }

    public void delete(String id) {
        sessions.remove(id);
    }

    private void expireIdle() {
        long now = System.currentTimeMillis();
        sessions.values().removeIf(s -> now - s.lastUsed() > IDLE_EXPIRY_MS);
    }

    public static class NoSuchElementException extends RuntimeException {
        public NoSuchElementException(String message) {
            super(message);
        }
    }
}
