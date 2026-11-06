package tradeexchange.simulator.backtest;

import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.orderbook.PriceLevel;
import tradeexchange.exchangeservice.matching.AuctionResult;
import tradeexchange.exchangeservice.rules.MarketRules;
import tradeexchange.exchangeservice.rules.SessionRules;
import tradeexchange.simulator.engine.EventInbox;
import tradeexchange.simulator.engine.OrderGateway;
import tradeexchange.simulator.engine.SimEvent;
import tradeexchange.simulator.market.MarketView;
import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;

/**
 * An exchange that runs inside the backtest: the real matching engine (matching-core),
 * driven synchronously, with no FIX, Kafka or threads.
 *
 * Implements the same {@link OrderGateway} the simulated traders use against the live
 * exchange, so they run unchanged. Their fills, cancels and the public feed (book + trades)
 * go to their {@link EventInbox} and are seen on the next tick, exactly as in the live system.
 * Orders placed by the strategy are reported straight back to the strategy.
 *
 * The engine applies the same {@link MarketRules} as the live exchange (fees, tick and lot
 * sizes, price bands, MARKET protection), so a backtest pays what live trading would.
 */
public class LocalExchange implements OrderGateway {

    public static final int DEPTH = 5;
    public static final String STRATEGY_ACCOUNT = "strategy";

    /** The public market for one symbol, as of the last change. */
    public record Quote(List<MarketView.Level> bids, List<MarketView.Level> asks, double last, String phase) {
        public double bestBid() { return bids.isEmpty() ? Double.NaN : bids.get(0).price(); }
        public double bestAsk() { return asks.isEmpty() ? Double.NaN : asks.get(0).price(); }
        public double mid() {
            return bids.isEmpty() || asks.isEmpty() ? Double.NaN : (bestBid() + bestAsk()) / 2;
        }
        /** A price to value a position at: mid, else last trade. */
        public double mark() {
            double m = mid();
            return Double.isNaN(m) ? last : m;
        }
    }

    private final MatchingEngine engine;
    private final EventInbox agentInbox;
    private final Consumer<SimEvent> strategyEvents;
    private final Set<String> strategyOrders = new HashSet<>();
    private final Map<String, Quote> quotes = new HashMap<>();
    private long tradeCount;

    public LocalExchange(EventInbox agentInbox, Consumer<SimEvent> strategyEvents) {
        this(agentInbox, strategyEvents, MarketRules.DEFAULT);
    }

    public LocalExchange(EventInbox agentInbox, Consumer<SimEvent> strategyEvents, MarketRules rules) {
        this(agentInbox, strategyEvents, rules, SessionRules.NONE, () -> 0L);
    }

    /**
     * @param session opening auction and circuit breakers, as on the live exchange
     * @param clock   simulated time in ms; {@link #advance} ends auctions that are due
     */
    public LocalExchange(EventInbox agentInbox, Consumer<SimEvent> strategyEvents, MarketRules rules,
                         SessionRules session, java.util.function.LongSupplier clock) {
        this.engine = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(), rules, session, clock);
        this.agentInbox = agentInbox;
        this.strategyEvents = strategyEvents;
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    /** Orders whose account is {@link #STRATEGY_ACCOUNT} report back to the strategy. */
    @Override
    public boolean newOrder(String orderId, String account, String symbol, Side side, Kind kind,
                            BigDecimal price, BigDecimal quantity) {
        return newOrder(orderId, account, symbol, side, kind, price, null, quantity);
    }

    @Override
    public boolean newOrder(String orderId, String account, String symbol, Side side, Kind kind,
                            BigDecimal price, BigDecimal stopPrice, BigDecimal quantity) {
        if (STRATEGY_ACCOUNT.equals(account)) strategyOrders.add(orderId);

        Order order = new Order();
        order.setOrderId(orderId);
        order.setClientId(account);
        order.setInstrumentId(symbol);
        order.setSide(side == Side.BUY ? OrderSide.BUY : OrderSide.SELL);
        order.setType(switch (kind) {
            case MARKET -> OrderType.MARKET;
            case STOP -> OrderType.STOP;
            case STOP_LIMIT -> OrderType.STOP_LIMIT;
            default -> OrderType.LIMIT;
        });
        order.setTimeInForce(kind == Kind.IOC ? TimeInForce.IOC : kind == Kind.FOK ? TimeInForce.FOK : TimeInForce.GTC);
        order.setPrice(kind == Kind.MARKET || kind == Kind.STOP ? null : price);
        order.setStopPrice(stopPrice);
        order.setQuantity(quantity);
        order.setRemainingQty(quantity);

        MatchResult result = engine.process(order);
        handle(symbol, result);
        for (MatchResult fired : result.getTriggered()) handle(symbol, fired);
        publishBook(symbol, lastTradeOf(result));
        return true;
    }

    private static double lastTradeOf(MatchResult result) {
        MatchResult latest = result;
        for (MatchResult fired : result.getTriggered()) if (fired.hasTraded()) latest = fired;
        return latest.hasTraded()
                ? latest.getTrades().get(latest.getTrades().size() - 1).getExecutionPrice().doubleValue()
                : Double.NaN;
    }

    /** Reports one processed order's trades (both sides) and, if it stopped working, that it is done. */
    private void handle(String symbol, MatchResult result) {
        String orderId = result.getOrder().getOrderId();
        for (Trade t : result.getTrades()) {
            double px = t.getExecutionPrice().doubleValue();
            double qty = t.getQuantity().doubleValue();
            report(t.getTaker(), qty, px);
            report(t.getMaker(), qty, px);
            int aggressor = t.getAggressorSide() == OrderSide.BUY ? 1 : -1;
            agentInbox.post(new SimEvent.TradePrint(symbol, px, qty, aggressor));
            strategyEvents.accept(new SimEvent.TradePrint(symbol, px, qty, aggressor));
            tradeCount++;
        }
        switch (result.getFinalStatus()) {
            case REJECTED -> done(orderId, true, result.getRejectReason());
            case PARTIAL_FILL -> { if (result.isRemainderCancelled()) done(orderId, false, "remainder cancelled"); }
            default -> { }
        }
    }

    /**
     * Ends auctions whose (simulated) time is up. Both sides of every auction trade were
     * resting orders, so each gets its fill; everyone sees the trades and the reopened book.
     */
    public void advance() {
        for (AuctionResult auction : engine.onTime(engine.now())) {
            String symbol = auction.instrumentId();
            for (Trade t : auction.getTradesOrEmpty()) {
                double px = t.getExecutionPrice().doubleValue();
                double qty = t.getQuantity().doubleValue();
                report(t.getTaker(), qty, px);
                report(t.getMaker(), qty, px);
                agentInbox.post(new SimEvent.TradePrint(symbol, px, qty, 0));
                strategyEvents.accept(new SimEvent.TradePrint(symbol, px, qty, 0));
                tradeCount++;
            }
            for (MatchResult fired : auction.triggered()) handle(symbol, fired);
            publishBook(symbol, auction.price() == null ? Double.NaN : auction.price().doubleValue());
        }
    }

    @Override
    public boolean cancel(String orderId, String symbol, Side side, BigDecimal quantity) {
        if (engine.cancel(orderId, symbol).isPresent()) {
            done(orderId, false, "cancelled");
            publishBook(symbol, Double.NaN);
        } else {
            // already filled or gone: tell the owner it is no longer working
            done(orderId, false, "not in book");
        }
        return true;
    }

    /** One side of a trade: this fill's quantity, price and fee, plus what is left of the order. */
    private void report(Trade.FillState f, double quantity, double price) {
        route(f.orderId(), new SimEvent.Fill(f.orderId(), quantity, price, f.leavesQty().doubleValue(),
                f.fee().doubleValue()));
    }

    private void done(String orderId, boolean rejected, String reason) {
        route(orderId, new SimEvent.OrderDone(orderId, rejected, reason));
    }

    private void route(String orderId, SimEvent event) {
        if (strategyOrders.contains(orderId)) {
            strategyEvents.accept(event);
            if (event instanceof SimEvent.OrderDone
                    || (event instanceof SimEvent.Fill f && f.leaves() <= 1e-9)) {
                strategyOrders.remove(orderId);
            }
        } else {
            agentInbox.post(event);
        }
    }

    private void publishBook(String symbol, double lastTrade) {
        OrderBook book = engine.getBook(symbol);
        if (book == null) return;
        List<MarketView.Level> bids = levels(book.topBids(DEPTH));
        List<MarketView.Level> asks = levels(book.topAsks(DEPTH));
        Quote prev = quotes.get(symbol);
        double last = !Double.isNaN(lastTrade) ? lastTrade : prev != null ? prev.last() : Double.NaN;
        String phase = book.getPhase().name();
        quotes.put(symbol, new Quote(bids, asks, last, phase));
        agentInbox.post(new SimEvent.Depth(symbol, bids, asks, phase));
    }

    private static List<MarketView.Level> levels(List<PriceLevel> levels) {
        return levels.stream()
                .map(l -> new MarketView.Level(l.price.doubleValue(), l.getTotalQuantity().doubleValue()))
                .toList();
    }

    public Quote quote(String symbol) {
        return quotes.getOrDefault(symbol, new Quote(List.of(), List.of(), Double.NaN, "CONTINUOUS"));
    }

    public MarketRules rules() {
        return engine.getRules();
    }

    public long tradeCount() {
        return tradeCount;
    }
}
