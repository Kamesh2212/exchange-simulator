package tradeexchange.simulator.backtest;

import tradeexchange.exchangeservice.rules.MarketRules;
import tradeexchange.exchangeservice.rules.SessionRules;
import tradeexchange.simulator.config.SimulatorProperties;
import tradeexchange.simulator.engine.EventInbox;
import tradeexchange.simulator.engine.OrderGateway;
import tradeexchange.simulator.engine.SimEvent;
import tradeexchange.simulator.engine.SimulationEngine;
import tradeexchange.simulator.market.MarketView;
import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * One backtest: a private copy of the market (in-process exchange + the simulated traders,
 * seeded so it is repeatable) plus the strategy being tested.
 *
 * Time only moves when the strategy calls {@link #step}: its orders are applied at the current
 * moment, then the market advances the requested number of ticks. A strategy that answers
 * quickly gets through a simulated trading day in seconds.
 */
public class BacktestSession {

    // ---------------------------------------------------------------- API shapes

    /** op: BUY / SELL (with type MARKET | LIMIT | IOC) or CANCEL (with orderId). */
    /**
     * op: BUY / SELL with type MARKET | LIMIT | IOC | FOK | STOP | STOP_LIMIT, or CANCEL with orderId.
     * LIMIT / IOC / FOK / STOP_LIMIT need a price; STOP / STOP_LIMIT need a stopPrice.
     */
    public record Action(String op, String symbol, String type, Double quantity, Double price, String orderId,
                         Double stopPrice) {
        public Action(String op, String symbol, String type, Double quantity, Double price, String orderId) {
            this(op, symbol, type, quantity, price, orderId, null);
        }
    }

    /** @param phase OPENING_AUCTION, CONTINUOUS or HALTED: MARKET / IOC orders only work when CONTINUOUS */
    public record MarketSnapshot(Double bid, Double ask, Double last, Double mid,
                                 List<double[]> bids, List<double[]> asks, String phase) {}

    public record FillReport(String orderId, String symbol, String side, double quantity, double price,
                             double fee, long tick) {}

    public record Closed(String orderId, String reason) {}

    public record OrderView(String orderId, String symbol, String side, String type, Double price, Double stopPrice,
                            double quantity, double remaining) {}

    public record PositionView(double quantity, double available, double averageCost) {}

    public record AccountView(double cash, double reservedCash, double availableCash, double equity,
                              double realizedPnl, double feesPaid, Map<String, PositionView> positions) {}

    public record Placed(int index, String orderId) {}

    public record Rejected(int index, String reason) {}

    public record Observation(String id, long tick, long ticksRemaining, boolean done, double timeSeconds,
                              Map<String, MarketSnapshot> markets, List<FillReport> fills, List<Closed> closed,
                              List<OrderView> openOrders, AccountView account, List<Placed> placed,
                              List<Rejected> rejected) {}

    // ---------------------------------------------------------------- state

    private final String id;
    private final long seed;
    private final int totalTicks;
    private final double startingCash;
    private final double tickSeconds;
    private final Map<String, BigDecimal> tickSizes = new LinkedHashMap<>();

    private final LocalExchange exchange;
    private final SimulationEngine market;
    private final StrategyAccount account;

    private final double[] equity;
    private final Map<String, Double> startMarks = new LinkedHashMap<>();
    private final List<FillReport> newFills = new ArrayList<>();
    private final List<Closed> newClosed = new ArrayList<>();
    private int tick;
    private long simMs;   // simulated time since the market opened (warm-up included)
    private final long tickMs;
    private long orderSeq;
    private volatile long lastUsed = System.currentTimeMillis();

    public BacktestSession(String id, SimulatorProperties base, long seed, int ticks, int warmupTicks, double startingCash) {
        this(id, base, seed, ticks, warmupTicks, startingCash, MarketRules.DEFAULT, SessionRules.DEFAULT);
    }

    /** @param session opening auction and circuit breakers, timed on the backtest's simulated clock */
    public BacktestSession(String id, SimulatorProperties base, long seed, int ticks, int warmupTicks, double startingCash,
                           MarketRules rules, SessionRules session) {
        this.id = id;
        this.tickMs = base.tickMs();
        this.seed = seed;
        this.totalTicks = ticks;
        this.startingCash = startingCash;
        this.tickSeconds = base.tickMs() / 1000.0;
        base.instruments().forEach(i -> tickSizes.put(i.symbol(), i.tickSize()));

        SimulatorProperties props = new SimulatorProperties(false, base.tickMs(), seed, base.instrumentServiceUrl(),
                base.fix(), base.instruments(), base.news(), base.agents());
        EventInbox inbox = new EventInbox();
        this.exchange = new LocalExchange(inbox, this::onStrategyEvent, rules, session, () -> simMs);
        this.market = new SimulationEngine(props, exchange, inbox);
        this.account = new StrategyAccount(startingCash, rules.takerFeeRate().doubleValue());
        this.equity = new double[ticks + 1];

        // let the simulated traders build a book before the strategy arrives
        // (the market opens with its auction during the warm-up)
        for (int i = 0; i < warmupTicks; i++) advanceOneTick();
        for (String s : tickSizes.keySet()) startMarks.put(s, exchange.quote(s).mark());
        equity[0] = startingCash;
    }

    // ---------------------------------------------------------------- the loop

    /** The current state without acting or advancing time. */
    public synchronized Observation peek() {
        lastUsed = System.currentTimeMillis();
        newFills.clear();
        newClosed.clear();
        return observe(new ArrayList<>(), new ArrayList<>());
    }

    /** Apply the strategy's actions now, then advance the market {@code advance} ticks. */
    public synchronized Observation step(List<Action> actions, int advance) {
        lastUsed = System.currentTimeMillis();
        newFills.clear();
        newClosed.clear();
        List<Placed> placed = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();

        if (isDone()) {
            if (actions != null && !actions.isEmpty()) rejected.add(new Rejected(0, "Backtest is finished"));
            return observe(placed, rejected);
        }

        List<Action> list = actions == null ? List.of() : actions;
        for (int i = 0; i < list.size(); i++) {
            String error = apply(list.get(i), i, placed);
            if (error != null) rejected.add(new Rejected(i, error));
        }

        int n = Math.max(1, Math.min(advance, totalTicks - tick));
        for (int i = 0; i < n; i++) {
            advanceOneTick();
            tick++;
            equity[tick] = account.equity(this::mark);
        }
        return observe(placed, rejected);
    }

    /** Simulated time moves one tick: due auctions end, then the simulated traders act. */
    private void advanceOneTick() {
        simMs += tickMs;
        exchange.advance();
        market.tick();
    }

    private String apply(Action a, int index, List<Placed> placed) {
        if (a == null || a.op() == null) return "Missing op";
        String op = a.op().toUpperCase(Locale.ROOT);

        if (op.equals("CANCEL")) {
            StrategyAccount.Working w = a.orderId() == null ? null : account.workingOrder(a.orderId());
            if (w == null) return "No working order " + a.orderId();
            exchange.cancel(w.id(), w.symbol(), w.side(), BigDecimal.valueOf(w.remaining()));
            return null;
        }
        if (!op.equals("BUY") && !op.equals("SELL")) return "op must be BUY, SELL or CANCEL";

        String symbol = a.symbol() == null ? "" : a.symbol().toUpperCase(Locale.ROOT);
        BigDecimal tickSize = tickSizes.get(symbol);
        if (tickSize == null) return "Unknown symbol " + a.symbol() + " (trading: " + tickSizes.keySet() + ")";
        String type = a.type() == null ? "MARKET" : a.type().toUpperCase(Locale.ROOT);
        if (!Set.of("MARKET", "LIMIT", "IOC", "FOK", "STOP", "STOP_LIMIT").contains(type)) {
            return "type must be MARKET, LIMIT, IOC, FOK, STOP or STOP_LIMIT";
        }
        double qty = a.quantity() == null ? 0 : Math.floor(a.quantity());
        if (qty < 1) return "quantity must be a whole number >= 1";
        Double price = null;
        if (!type.equals("MARKET") && !type.equals("STOP")) {
            if (a.price() == null || !(a.price() > 0)) return type + " orders need a price > 0";
            price = BigDecimal.valueOf(a.price()).divide(tickSize, 0, RoundingMode.HALF_UP).multiply(tickSize).doubleValue();
        }
        Double stop = null;
        if (type.startsWith("STOP")) {
            if (a.stopPrice() == null || !(a.stopPrice() > 0)) return type + " orders need a stopPrice > 0";
            stop = BigDecimal.valueOf(a.stopPrice()).divide(tickSize, 0, RoundingMode.HALF_UP).multiply(tickSize).doubleValue();
        }

        Side side = op.equals("BUY") ? Side.BUY : Side.SELL;
        String orderId = "BT-" + (++orderSeq);
        String error = account.reserve(orderId, symbol, side, type, price == null ? Double.NaN : price,
                stop == null ? Double.NaN : stop, qty, mark(symbol));
        if (error != null) return error;

        placed.add(new Placed(index, orderId));
        OrderGateway.Kind kind = OrderGateway.Kind.valueOf(type);
        exchange.newOrder(orderId, LocalExchange.STRATEGY_ACCOUNT, symbol, side, kind,
                price == null ? null : BigDecimal.valueOf(price).setScale(tickSize.scale(), RoundingMode.HALF_UP),
                stop == null ? null : BigDecimal.valueOf(stop).setScale(tickSize.scale(), RoundingMode.HALF_UP),
                BigDecimal.valueOf(qty));
        return null;
    }

    private void onStrategyEvent(SimEvent event) {
        switch (event) {
            case SimEvent.Fill f -> {
                StrategyAccount.Working w = account.workingOrder(f.orderId());
                if (w == null) return;
                account.onFill(f.orderId(), f.quantity(), f.price(), f.leaves(), f.fee());
                newFills.add(new FillReport(f.orderId(), w.symbol(), w.side().name(), f.quantity(), f.price(),
                        f.fee(), tick));
            }
            case SimEvent.OrderDone d -> {
                if (account.isWorking(d.orderId())) {
                    account.onDone(d.orderId());
                    newClosed.add(new Closed(d.orderId(), d.reason()));
                }
            }
            default -> { }
        }
    }

    // ---------------------------------------------------------------- views

    private double mark(String symbol) {
        return exchange.quote(symbol).mark();
    }

    public boolean isDone() {
        return tick >= totalTicks;
    }

    private Observation observe(List<Placed> placed, List<Rejected> rejected) {
        Map<String, MarketSnapshot> markets = new LinkedHashMap<>();
        for (String s : tickSizes.keySet()) {
            LocalExchange.Quote q = exchange.quote(s);
            markets.put(s, new MarketSnapshot(n(q.bestBid()), n(q.bestAsk()), n(q.last()), n(q.mid()),
                    levels(q.bids()), levels(q.asks()), q.phase()));
        }
        List<OrderView> open = account.working().stream()
                .map(w -> new OrderView(w.id(), w.symbol(), w.side().name(), w.type(), n(w.price()), n(w.stopPrice()),
                        w.quantity(), w.remaining()))
                .toList();
        Map<String, PositionView> positions = new LinkedHashMap<>();
        account.positions().forEach((s, p) -> positions.put(s, new PositionView(p.quantity(), p.available(), round(p.averageCost()))));
        AccountView acct = new AccountView(round(account.cash()), round(account.reservedCash()), round(account.availableCash()),
                round(account.equity(this::mark)), round(account.realizedPnl()), round(account.feesPaid()), positions);

        return new Observation(id, tick, totalTicks - tick, isDone(), round(tick * tickSeconds), markets,
                List.copyOf(newFills), List.copyOf(newClosed), open, acct, placed, rejected);
    }

    public synchronized BacktestMetrics metrics() {
        Map<String, Double> buyAndHold = new LinkedHashMap<>();
        startMarks.forEach((s, start) -> {
            double end = mark(s);
            if (start > 0 && !Double.isNaN(end)) buyAndHold.put(s, round((end / start - 1) * 100));
        });
        return BacktestMetrics.compute(startingCash, equity, tick, 60.0 / tickSeconds,
                account.realizedPnl(), account.unrealizedPnl(this::mark), account.feesPaid(), account.fills(),
                account.winningSells(), account.losingSells(), buyAndHold);
    }

    private static List<double[]> levels(List<MarketView.Level> levels) {
        return levels.stream().map(l -> new double[]{l.price(), l.quantity()}).toList();
    }

    private static Double n(double v) {
        return Double.isNaN(v) ? null : v;
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    public MarketRules rules() { return exchange.rules(); }
    public String id() { return id; }
    public long seed() { return seed; }
    public int totalTicks() { return totalTicks; }
    public long lastUsed() { return lastUsed; }
}
