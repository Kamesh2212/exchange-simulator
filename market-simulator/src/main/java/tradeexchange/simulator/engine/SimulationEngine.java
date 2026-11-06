package tradeexchange.simulator.engine;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tradeexchange.simulator.agent.*;
import tradeexchange.simulator.config.SimulatorProperties;
import tradeexchange.simulator.market.FairValue;
import tradeexchange.simulator.market.MarketView;
import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs the simulated market. Every tick, on one dedicated thread:
 *   1. apply everything that arrived since the last tick (fills, cancels, depth, trades),
 *   2. move each instrument's hidden fair value (and occasionally fire a news jump),
 *   3. let every agent act on every instrument, in a shuffled order.
 *
 * All agent and market-view state is only touched on that thread.
 */
@Slf4j
@Component
public class SimulationEngine implements OrderSender {

    public record NewsEvent(Instant at, String symbol, double movePct, boolean manual) {}

    private final SimulatorProperties props;
    private final OrderGateway gateway;
    private final EventInbox inbox;
    private final Random rng;

    private final Map<String, SimulatorProperties.Instrument> instruments = new LinkedHashMap<>();
    private final Map<String, MarketView> views = new LinkedHashMap<>();
    private final Map<String, FairValue> fairValues = new LinkedHashMap<>();
    private final List<Agent> agents = new ArrayList<>();
    private final Map<String, Agent> orderOwner = new HashMap<>();
    private final Deque<NewsEvent> news = new ArrayDeque<>();

    private final AtomicLong tick = new AtomicLong();
    private final AtomicLong ordersSent = new AtomicLong();
    private final AtomicLong fills = new AtomicLong();
    private final AtomicLong rejects = new AtomicLong();

    private ScheduledExecutorService executor;
    private volatile boolean running;

    public SimulationEngine(SimulatorProperties props, OrderGateway gateway, EventInbox inbox) {
        this.props = props;
        this.gateway = gateway;
        this.inbox = inbox;
        this.rng = new Random(props.seed());

        for (var inst : props.instruments()) {
            instruments.put(inst.symbol(), inst);
            views.put(inst.symbol(), new MarketView(inst.symbol(), inst.initialPrice().doubleValue()));
            fairValues.put(inst.symbol(), new FairValue(inst.initialPrice().doubleValue(), inst.volatilityPerTick()));
        }
        createAgents(props.agents());
    }

    private void createAgents(SimulatorProperties.Agents a) {
        int n = 0;
        for (int i = 0; i < a.marketMakers(); i++) agents.add(new MarketMaker("mm-" + i, new Random(props.seed() + ++n)));
        for (int i = 0; i < a.noiseTraders(); i++) agents.add(new NoiseTrader("noise-" + i, new Random(props.seed() + ++n)));
        for (int i = 0; i < a.momentumTraders(); i++) agents.add(new MomentumTrader("momentum-" + i, new Random(props.seed() + ++n)));
        for (int i = 0; i < a.meanReversionTraders(); i++) agents.add(new MeanReversionTrader("meanrev-" + i, new Random(props.seed() + ++n)));
        for (int i = 0; i < a.informedTraders(); i++) agents.add(new InformedTrader("informed-" + i, new Random(props.seed() + ++n)));
    }

    // ------------------------------------------------------------------ lifecycle

    public synchronized void start() {
        if (running) return;
        running = true;
        if (executor == null) {
            executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "simulation");
                t.setDaemon(true);
                return t;
            });
            executor.scheduleAtFixedRate(this::safeTick, 0, props.tickMs(), TimeUnit.MILLISECONDS);
        }
        log.info("Market simulation started: {} agents on {}", agents.size(), instruments.keySet());
    }

    /** Stops trading and cancels every working agent order. */
    public synchronized void stop() {
        if (!running) return;
        running = false;
        onSimThread(() -> {
            for (Agent agent : agents) {
                for (OpenOrder o : List.copyOf(agent.account().openOrders())) {
                    if (!o.cancelRequested()) cancel(agent, o);
                }
            }
            return null;
        });
        log.info("Market simulation stopped");
    }

    public boolean isRunning() {
        return running;
    }

    private void safeTick() {
        try {
            if (running && gateway.isConnected()) tick();
            else applyEvents();   // keep views fresh even while paused
        } catch (Exception e) {
            log.error("Simulation tick failed: {}", e.getMessage(), e);
        }
    }

    /** One simulation step. Public so tests can drive the engine without a scheduler. */
    public void tick() {
        long t = tick.incrementAndGet();
        applyEvents();

        views.values().forEach(MarketView::decayFlow);
        for (var e : fairValues.entrySet()) {
            e.getValue().step(rng);
            if (rng.nextDouble() < props.news().probabilityPerTick()) {
                double move = (rng.nextDouble() * 2 - 1) * props.news().maxMovePct();
                applyNews(e.getKey(), move, false);
            }
        }

        List<Agent> order = new ArrayList<>(agents);
        Collections.shuffle(order, rng);
        for (Agent agent : order) {
            for (String symbol : instruments.keySet()) {
                // in an auction or a halt only resting orders count: market makers quote (and
                // set the reopening price); traders who need an immediate fill wait
                if (!views.get(symbol).isOpen() && !(agent instanceof MarketMaker)) continue;
                agent.onTick(context(symbol, t), this);
            }
        }
    }

    private TickContext context(String symbol, long t) {
        return new TickContext(symbol, views.get(symbol),
                instruments.get(symbol).tickSize().doubleValue(), fairValues.get(symbol).get(), t);
    }

    private void applyEvents() {
        for (SimEvent event : inbox.drain()) {
            switch (event) {
                case SimEvent.Depth d -> {
                    MarketView v = views.get(d.symbol());
                    if (v != null) {
                        v.onDepth(d.bids(), d.asks());
                        v.onPhase(d.phase());
                    }
                }
                case SimEvent.TradePrint p -> {
                    MarketView v = views.get(p.symbol());
                    if (v != null) v.onTrade(p.price(), p.quantity(), p.aggressorSign());
                }
                case SimEvent.Fill f -> {
                    Agent owner = orderOwner.get(f.orderId());
                    if (owner == null) continue;
                    fills.incrementAndGet();
                    if (owner.account().onFill(f.orderId(), f.quantity(), f.price(), f.leaves())) {
                        orderOwner.remove(f.orderId());
                    }
                }
                case SimEvent.SessionReset r -> {
                    int dropped = orderOwner.size();
                    for (Agent agent : agents) {
                        for (OpenOrder o : List.copyOf(agent.account().openOrders())) agent.account().onDone(o.id);
                    }
                    orderOwner.clear();
                    log.info("FIX session reset: forgot {} working orders", dropped);
                }
                case SimEvent.OrderDone d -> {
                    Agent owner = orderOwner.remove(d.orderId());
                    if (owner != null) owner.account().onDone(d.orderId());
                    if (d.rejected()) {
                        rejects.incrementAndGet();
                        log.debug("Agent order {} rejected: {}", d.orderId(), d.reason());
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ news

    /** Shocks an instrument's fair value, e.g. +3 for good news. Informed traders react; everyone else follows the price. */
    public void triggerNews(String symbol, double movePct) {
        if (!fairValues.containsKey(symbol)) throw new IllegalArgumentException("Unknown symbol " + symbol);
        onSimThread(() -> {
            applyNews(symbol, movePct, true);
            return null;
        });
    }

    private void applyNews(String symbol, double movePct, boolean manual) {
        fairValues.get(symbol).jump(movePct);
        news.addFirst(new NewsEvent(Instant.now(), symbol, Math.round(movePct * 100) / 100.0, manual));
        while (news.size() > 20) news.removeLast();
        log.info("NEWS {}: fair value {} {}%", symbol, movePct >= 0 ? "+" : "", String.format("%.2f", movePct));
    }

    // ------------------------------------------------------------------ OrderSender (called by agents)

    @Override
    public String limit(Agent agent, String symbol, Side side, double price, double quantity) {
        return send(agent, symbol, side, OrderGateway.Kind.LIMIT, price, quantity);
    }

    @Override
    public String ioc(Agent agent, String symbol, Side side, double price, double quantity) {
        return send(agent, symbol, side, OrderGateway.Kind.IOC, price, quantity);
    }

    @Override
    public String market(Agent agent, String symbol, Side side, double quantity) {
        return send(agent, symbol, side, OrderGateway.Kind.MARKET, Double.NaN, quantity);
    }

    @Override
    public void cancel(Agent agent, OpenOrder order) {
        gateway.cancel(order.id, order.symbol, order.side, qty(order.remaining()));
    }

    private String send(Agent agent, String symbol, Side side, OrderGateway.Kind kind, double price, double quantity) {
        BigDecimal q = qty(quantity);
        if (q.signum() <= 0) return null;
        BigDecimal px = null;
        if (kind != OrderGateway.Kind.MARKET) {
            if (!(price > 0)) return null;
            px = price(symbol, withinBand(symbol, price));
        }

        String id = "SIM-" + UUID.randomUUID();
        OpenOrder open = new OpenOrder(id, symbol, side, px == null ? Double.NaN : px.doubleValue(),
                q.doubleValue(), tick.get());
        agent.account().track(open);
        orderOwner.put(id, agent);

        if (!gateway.newOrder(id, agent.id(), symbol, side, kind, px, q)) {
            agent.account().onDone(id);
            orderOwner.remove(id);
            return null;
        }
        ordersSent.incrementAndGet();
        return id;
    }

    /**
     * The exchange rejects limit prices more than 10% from the last trade (price band). Keep
     * agents just inside it, so after big news they step the price towards fair value instead
     * of having every order rejected and the price frozen.
     */
    static final double MAX_DISTANCE_FROM_LAST = 0.09;

    private double withinBand(String symbol, double price) {
        double last = views.get(symbol).lastTrade();
        if (Double.isNaN(last) || !(last > 0)) return price;
        return Math.max(last * (1 - MAX_DISTANCE_FROM_LAST), Math.min(last * (1 + MAX_DISTANCE_FROM_LAST), price));
    }

    private BigDecimal price(String symbol, double price) {
        BigDecimal tickSize = instruments.get(symbol).tickSize();
        return BigDecimal.valueOf(price).divide(tickSize, 0, RoundingMode.HALF_UP)
                .multiply(tickSize).setScale(tickSize.scale(), RoundingMode.HALF_UP);
    }

    private static BigDecimal qty(double quantity) {
        return BigDecimal.valueOf(Math.max(0, Math.round(quantity)));
    }

    // ------------------------------------------------------------------ status (read on the sim thread)

    public record InstrumentStatus(String symbol, double fairValue, Double lastTrade, Double bestBid,
                                   Double bestAsk, Double spread, long trades, double volume) {}

    public record Status(boolean running, boolean connected, long tick, int agents, long ordersSent,
                         long fills, long rejects, List<InstrumentStatus> instruments, List<NewsEvent> news) {}

    public record AgentStatus(String id, String type, double pnl, double cash, Map<String, Double> positions,
                              int openOrders, long fills) {}

    public Status status() {
        return onSimThread(() -> new Status(running, gateway.isConnected(), tick.get(), agents.size(),
                ordersSent.get(), fills.get(), rejects.get(),
                instruments.keySet().stream().map(this::instrumentStatus).toList(),
                List.copyOf(news)));
    }

    public List<AgentStatus> agentStatus() {
        return onSimThread(() -> agents.stream()
                .map(a -> new AgentStatus(a.id(), a.type(),
                        round2(a.account().pnl(this::mark)), round2(a.account().cash()),
                        Map.copyOf(a.account().positions()), a.account().openOrders().size(),
                        a.account().fills()))
                .sorted(Comparator.comparingDouble(AgentStatus::pnl).reversed())
                .toList());
    }

    private InstrumentStatus instrumentStatus(String symbol) {
        MarketView v = views.get(symbol);
        double bid = v.bestBid(), ask = v.bestAsk();
        return new InstrumentStatus(symbol, round2(fairValues.get(symbol).get()),
                nanToNull(v.lastTrade()), nanToNull(bid), nanToNull(ask),
                Double.isNaN(bid) || Double.isNaN(ask) ? null : round2(ask - bid),
                v.tradeCount(), v.volume());
    }

    private double mark(String symbol) {
        MarketView v = views.get(symbol);
        return v == null ? Double.NaN : v.reference();
    }

    // when the scheduler isn't running (tests, not started yet) just run inline
    private <T> T onSimThread(Callable<T> task) {
        try {
            if (executor == null || Thread.currentThread().getName().equals("simulation")) return task.call();
            return executor.submit(task).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Simulation thread unavailable: " + e.getMessage(), e);
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static Double nanToNull(double v) {
        return Double.isNaN(v) ? null : round2(v);
    }

    // ---- test hooks ----
    MarketView view(String symbol) { return views.get(symbol); }
    List<Agent> agents() { return agents; }
    double fairValue(String symbol) { return fairValues.get(symbol).get(); }
}
