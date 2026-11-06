package tradeexchange.simulator.engine;

import org.junit.jupiter.api.Test;
import tradeexchange.simulator.agent.*;
import tradeexchange.simulator.config.SimulatorProperties;
import tradeexchange.simulator.market.MarketView;
import tradeexchange.simulator.market.Side;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/** Drives the engine tick by tick against a fake exchange connection. */
class SimulationEngineTest {

    /** Records what the engine sends instead of talking FIX. */
    static class FakeGateway implements OrderGateway {
        record Sent(String id, String account, String symbol, Side side, Kind kind, BigDecimal price, BigDecimal qty) {}
        final List<Sent> orders = new ArrayList<>();
        final List<String> cancels = new ArrayList<>();

        @Override public boolean isConnected() { return true; }

        @Override
        public boolean newOrder(String id, String account, String symbol, Side side, Kind kind,
                                BigDecimal price, BigDecimal qty) {
            orders.add(new Sent(id, account, symbol, side, kind, price, qty));
            return true;
        }

        @Override
        public boolean cancel(String id, String symbol, Side side, BigDecimal qty) {
            cancels.add(id);
            return true;
        }
    }

    private static SimulatorProperties props(int mm, int noise, int mom, int mr, int informed, long seed) {
        return new SimulatorProperties(false, 250, seed, "http://unused",
                new SimulatorProperties.Fix("localhost", 9876, "SIMBROKER", "LSE"),
                List.of(new SimulatorProperties.Instrument("AAPL", "Apple", new BigDecimal("100.00"),
                        new BigDecimal("0.01"), 0.0)),
                new SimulatorProperties.News(0.0, 3.0),
                new SimulatorProperties.Agents(mm, noise, mom, mr, informed));
    }

    @Test
    void marketMakersQuoteBothSidesAroundThePriceOnTheFirstTick() {
        FakeGateway gw = new FakeGateway();
        SimulationEngine engine = new SimulationEngine(props(2, 0, 0, 0, 0, 1), gw, new EventInbox());

        engine.tick();

        assertThat(gw.orders).hasSize(8);   // 2 market makers x (inner + outer quote) x 2 sides
        assertThat(gw.orders).allMatch(o -> o.kind() == OrderGateway.Kind.LIMIT);
        assertThat(gw.orders).filteredOn(o -> o.side() == Side.BUY)
                .allMatch(o -> o.price().compareTo(new BigDecimal("100.00")) < 0);
        assertThat(gw.orders).filteredOn(o -> o.side() == Side.SELL)
                .allMatch(o -> o.price().compareTo(new BigDecimal("100.00")) > 0);
        assertThat(gw.orders).allMatch(o -> o.price().scale() == 2);
        // each market maker's outer quote sits behind its inner one: depth beyond the best price
        var bids = gw.orders.stream().filter(o -> o.side() == Side.BUY).map(FakeGateway.Sent::price).sorted().toList();
        assertThat(bids.get(0)).isLessThan(bids.get(bids.size() - 1));
    }

    @Test
    void quotesAreNotChurnedWhenNothingMoves() {
        FakeGateway gw = new FakeGateway();
        SimulationEngine engine = new SimulationEngine(props(1, 0, 0, 0, 0, 1), gw, new EventInbox());

        engine.tick();
        engine.tick();
        engine.tick();

        assertThat(gw.orders).hasSize(4);
        assertThat(gw.cancels).isEmpty();
    }

    @Test
    void fillsUpdateTheAgentsBooks() {
        FakeGateway gw = new FakeGateway();
        EventInbox inbox = new EventInbox();
        SimulationEngine engine = new SimulationEngine(props(1, 0, 0, 0, 0, 1), gw, inbox);
        engine.tick();
        var bid = gw.orders.stream().filter(o -> o.side() == Side.BUY).findFirst().orElseThrow();

        inbox.post(new SimEvent.Fill(bid.id(), 10, bid.price().doubleValue(), bid.qty().doubleValue() - 10, 0));
        engine.tick();

        Agent mm = engine.agents().get(0);
        assertThat(mm.account().position("AAPL")).isEqualTo(10);
        assertThat(mm.account().cash()).isEqualTo(-10 * bid.price().doubleValue(), org.assertj.core.data.Offset.offset(1e-9));
        assertThat(mm.account().fills()).isEqualTo(1);
    }

    @Test
    void depthAndTradesFromTheExchangeUpdateTheView() {
        EventInbox inbox = new EventInbox();
        SimulationEngine engine = new SimulationEngine(props(0, 0, 0, 0, 0, 1), new FakeGateway(), inbox);

        inbox.post(new SimEvent.Depth("AAPL", List.of(new MarketView.Level(99.9, 50)), List.of(new MarketView.Level(100.1, 40))));
        inbox.post(new SimEvent.TradePrint("AAPL", 100.05, 7, 1));
        engine.tick();

        MarketView v = engine.view("AAPL");
        assertThat(v.bestBid()).isEqualTo(99.9);
        assertThat(v.bestAsk()).isEqualTo(100.1);
        assertThat(v.lastTrade()).isEqualTo(100.05);
        assertThat(v.volume()).isEqualTo(7);
    }

    @Test
    void rejectedOrCancelledOrdersStopBeingTracked() {
        FakeGateway gw = new FakeGateway();
        EventInbox inbox = new EventInbox();
        SimulationEngine engine = new SimulationEngine(props(1, 0, 0, 0, 0, 1), gw, inbox);
        engine.tick();

        gw.orders.forEach(o -> inbox.post(new SimEvent.OrderDone(o.id(), true, "test")));
        engine.tick();   // market maker sees no quotes and re-quotes

        assertThat(engine.status().rejects()).isEqualTo(4);
        assertThat(gw.orders).hasSize(8);
    }

    @Test
    void sameSeedGivesTheSameOrderFlow() {
        FakeGateway a = new FakeGateway(), b = new FakeGateway();
        SimulationEngine e1 = new SimulationEngine(props(2, 5, 0, 0, 1, 7), a, new EventInbox());
        SimulationEngine e2 = new SimulationEngine(props(2, 5, 0, 0, 1, 7), b, new EventInbox());

        for (int i = 0; i < 50; i++) { e1.tick(); e2.tick(); }

        assertThat(a.orders).hasSameSizeAs(b.orders);
        for (int i = 0; i < a.orders.size(); i++) {
            assertThat(a.orders.get(i).account()).isEqualTo(b.orders.get(i).account());
            assertThat(a.orders.get(i).side()).isEqualTo(b.orders.get(i).side());
            assertThat(a.orders.get(i).price()).isEqualTo(b.orders.get(i).price());
        }
    }

    @Test
    void afterBigNewsInformedTradersStayInsideThePriceBand() {
        FakeGateway gw = new FakeGateway();
        EventInbox inbox = new EventInbox();
        SimulationEngine engine = new SimulationEngine(props(0, 0, 0, 0, 2, 1), gw, inbox);
        inbox.post(new SimEvent.Depth("AAPL", List.of(new MarketView.Level(99.9, 500)), List.of(new MarketView.Level(100.1, 500))));
        inbox.post(new SimEvent.TradePrint("AAPL", 100.0, 10, 0));

        engine.triggerNews("AAPL", 20);   // fair value 120: 20% above the last trade
        engine.tick();

        // a limit at ~120 would be rejected by the exchange's ±10% band; agents cap at 9%
        assertThat(gw.orders).isNotEmpty();
        assertThat(gw.orders).allSatisfy(o -> assertThat(o.price()).isLessThanOrEqualTo(new BigDecimal("109.00")));
    }

    @Test
    void newsMovesTheHiddenFairValue() {
        SimulationEngine engine = new SimulationEngine(props(0, 0, 0, 0, 0, 1), new FakeGateway(), new EventInbox());

        engine.triggerNews("AAPL", 10);

        assertThat(engine.fairValue("AAPL")).isEqualTo(110.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(engine.status().news()).singleElement().satisfies(n -> {
            assertThat(n.symbol()).isEqualTo("AAPL");
            assertThat(n.manual()).isTrue();
        });
    }

    @Test
    void stopCancelsEveryWorkingOrder() {
        FakeGateway gw = new FakeGateway();
        SimulationEngine engine = new SimulationEngine(props(3, 0, 0, 0, 0, 1), gw, new EventInbox());
        engine.tick();          // 3 market makers x 2 quotes
        setRunning(engine);     // as if started, without spinning up the scheduler thread

        engine.stop();

        assertThat(gw.cancels).hasSize(12);
        assertThat(engine.isRunning()).isFalse();
    }

    private static void setRunning(SimulationEngine e) {
        try {
            var f = SimulationEngine.class.getDeclaredField("running");
            f.setAccessible(true);
            f.set(e, true);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ---------------------------------------------------------------- individual strategies

    /** Captures agent actions without an engine. */
    static class Recorder implements OrderSender {
        record Action(String kind, Side side, double price, double qty) {}
        final List<Action> actions = new ArrayList<>();
        public String limit(Agent a, String s, Side side, double p, double q) { actions.add(new Action("LIMIT", side, p, q)); return "x"; }
        public String ioc(Agent a, String s, Side side, double p, double q) { actions.add(new Action("IOC", side, p, q)); return "x"; }
        public String market(Agent a, String s, Side side, double q) { actions.add(new Action("MARKET", side, Double.NaN, q)); return "x"; }
        public void cancel(Agent a, OpenOrder o) { actions.add(new Action("CANCEL", o.side, o.price, 0)); }
    }

    private static MarketView book(double bid, double ask) {
        MarketView v = new MarketView("AAPL", 100);
        v.onDepth(List.of(new MarketView.Level(bid, 100)), List.of(new MarketView.Level(ask, 100)));
        return v;
    }

    @Test
    void informedTraderBuysWhenTheMarketIsCheapVersusFairValue() {
        InformedTrader t = new InformedTrader("i", new Random(1));
        Recorder out = new Recorder();

        t.onTick(new TickContext("AAPL", book(94.9, 95.0), 0.01, 100.0, 10), out);

        assertThat(out.actions).singleElement().satisfies(a -> {
            assertThat(a.kind()).isEqualTo("IOC");
            assertThat(a.side()).isEqualTo(Side.BUY);
            assertThat(a.price()).isLessThan(100.0).isGreaterThan(95.0);
        });
    }

    @Test
    void informedTraderSellsWhenTheMarketIsRichAndIgnoresAFairMarket() {
        InformedTrader t = new InformedTrader("i", new Random(1));
        Recorder rich = new Recorder(), fair = new Recorder();

        t.onTick(new TickContext("AAPL", book(105.0, 105.1), 0.01, 100.0, 10), rich);
        new InformedTrader("j", new Random(1)).onTick(new TickContext("AAPL", book(99.99, 100.01), 0.01, 100.0, 10), fair);

        assertThat(rich.actions).singleElement().satisfies(a -> assertThat(a.side()).isEqualTo(Side.SELL));
        assertThat(fair.actions).isEmpty();
    }

    @Test
    void informedTraderCanActOnEveryInstrumentInTheSameTick() {
        // regression: one shared cooldown let the first symbol starve the rest
        InformedTrader t = new InformedTrader("i", new Random(1));
        Recorder out = new Recorder();
        MarketView aapl = book(94.9, 95.0);
        MarketView tsla = new MarketView("TSLA", 245);
        tsla.onDepth(List.of(new MarketView.Level(245.0, 100)), List.of(new MarketView.Level(245.1, 100)));

        t.onTick(new TickContext("AAPL", aapl, 0.01, 100.0, 10), out);   // cheap -> buy
        t.onTick(new TickContext("TSLA", tsla, 0.01, 240.0, 10), out);   // rich -> sell, same tick

        assertThat(out.actions).extracting(Recorder.Action::side).containsExactly(Side.BUY, Side.SELL);
    }

    @Test
    void momentumTraderFollowsAnUptrend() {
        MomentumTrader t = new MomentumTrader("m", new Random(1));
        MarketView v = book(109.9, 110.0);
        for (int i = 0; i < 60; i++) v.onTrade(100 + i * 0.2, 1);   // steady rise
        Recorder out = new Recorder();

        t.onTick(new TickContext("AAPL", v, 0.01, 0, 100), out);

        assertThat(out.actions).singleElement().satisfies(a -> {
            assertThat(a.side()).isEqualTo(Side.BUY);
            assertThat(a.kind()).isEqualTo("IOC");
        });
    }

    @Test
    void meanReversionTraderFadesASpike() {
        MeanReversionTrader t = new MeanReversionTrader("r", new Random(1));
        MarketView v = book(104.9, 105.0);
        for (int i = 0; i < 90; i++) v.onTrade(100, 1);
        v.onTrade(105, 1);   // +5% spike
        Recorder out = new Recorder();

        t.onTick(new TickContext("AAPL", v, 0.01, 0, 100), out);

        assertThat(out.actions).singleElement().satisfies(a -> assertThat(a.side()).isEqualTo(Side.SELL));
    }

    @Test
    void persistentBuyingPushesMarketMakerQuotesUp() {
        MarketView calm = new MarketView("AAPL", 100);
        MarketView bought = new MarketView("AAPL", 100);
        for (int i = 0; i < 10; i++) bought.onTrade(100, 50, +1);   // buyers kept lifting the offer
        calm.onTrade(100, 1, 0);

        Recorder c = new Recorder(), b = new Recorder();
        new MarketMaker("a", new Random(3)).onTick(new TickContext("AAPL", calm, 0.01, 0, 1), c);
        new MarketMaker("a", new Random(3)).onTick(new TickContext("AAPL", bought, 0.01, 0, 1), b);

        // quotes move up as a whole (and widen, since one-sided flow is risky to trade against)
        assertThat(mid(b)).isGreaterThan(mid(c));
        assertThat(spread(b)).isGreaterThan(spread(c));
    }

    private static double quote(Recorder r, Side side) {
        return r.actions.stream().filter(a -> a.side() == side).findFirst().orElseThrow().price();
    }

    private static double mid(Recorder r) {
        return (quote(r, Side.BUY) + quote(r, Side.SELL)) / 2;
    }

    private static double spread(Recorder r) {
        return quote(r, Side.SELL) - quote(r, Side.BUY);
    }

    @Test
    void orderFlowFadesOverTime() {
        MarketView v = new MarketView("AAPL", 100);
        v.onTrade(100, 100, +1);
        for (int i = 0; i < 100; i++) v.decayFlow();
        assertThat(Math.abs(v.signedFlow())).isLessThan(1.0);
    }

    @Test
    void marketMakerLeansQuotesAgainstItsInventory() {
        MarketMaker flat = new MarketMaker("a", new Random(3));
        MarketMaker longMm = new MarketMaker("b", new Random(3));
        // give the second one +200 shares via a fill
        longMm.account().track(new OpenOrder("o1", "AAPL", Side.BUY, 100, 200, 0));
        longMm.account().onFill("o1", 200, 100, 0);

        Recorder f = new Recorder(), l = new Recorder();
        MarketView v = new MarketView("AAPL", 100);
        flat.onTick(new TickContext("AAPL", v, 0.01, 0, 1), f);
        longMm.onTick(new TickContext("AAPL", v, 0.01, 0, 1), l);

        double flatAsk = f.actions.stream().filter(a -> a.side() == Side.SELL).findFirst().orElseThrow().price();
        double longAsk = l.actions.stream().filter(a -> a.side() == Side.SELL).findFirst().orElseThrow().price();
        assertThat(longAsk).isLessThan(flatAsk);   // long inventory -> cheaper offer to get rid of it
    }
}
