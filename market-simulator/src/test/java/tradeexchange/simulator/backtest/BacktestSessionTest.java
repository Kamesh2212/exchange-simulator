package tradeexchange.simulator.backtest;

import org.junit.jupiter.api.Test;
import tradeexchange.simulator.config.SimulatorProperties;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

/** Full backtests: real matching engine + the 21 simulated traders, in-process. */
class BacktestSessionTest {

    static final SimulatorProperties PROPS = new SimulatorProperties(false, 250, 1, "http://unused",
            new SimulatorProperties.Fix("localhost", 9876, "SIMBROKER", "LSE"),
            List.of(
                    new SimulatorProperties.Instrument("AAPL", "Apple", new BigDecimal("189.50"), new BigDecimal("0.01"), 0.0004),
                    new SimulatorProperties.Instrument("MSFT", "Microsoft", new BigDecimal("415.20"), new BigDecimal("0.01"), 0.0003)),
            new SimulatorProperties.News(0.0004, 3.0),
            new SimulatorProperties.Agents(3, 10, 3, 3, 2));

    private static BacktestSession session(long seed, int ticks) {
        return new BacktestSession("t", PROPS, seed, ticks, 240, 100_000);
    }

    private static BacktestSession.Action buy(String type, double qty, Double price) {
        return new BacktestSession.Action("BUY", "AAPL", type, qty, price, null);
    }

    private static BacktestSession.Action sell(String type, double qty, Double price) {
        return new BacktestSession.Action("SELL", "AAPL", type, qty, price, null);
    }

    @Test
    void warmupBuildsATwoSidedMarket() {
        var obs = session(7, 100).peek();
        var aapl = obs.markets().get("AAPL");
        assertThat(aapl.bid()).isNotNull();
        assertThat(aapl.ask()).isNotNull();
        assertThat(aapl.ask()).isGreaterThan(aapl.bid());
        assertThat(aapl.bids()).isNotEmpty();
        assertThat(obs.account().equity()).isEqualTo(100_000);
    }

    @Test
    void marketBuyFillsAgainstSimulatedLiquidityAndSettles() {
        BacktestSession s = session(7, 100);
        var obs = s.step(List.of(buy("MARKET", 10, null)), 1);

        assertThat(obs.rejected()).isEmpty();
        assertThat(obs.fills()).isNotEmpty();
        double filled = obs.fills().stream().mapToDouble(BacktestSession.FillReport::quantity).sum();
        double cost = obs.fills().stream().mapToDouble(f -> f.quantity() * f.price()).sum();
        assertThat(filled).isEqualTo(10);
        assertThat(obs.account().positions().get("AAPL").quantity()).isEqualTo(10);
        assertThat(obs.account().cash()).isCloseTo(100_000 - cost, offset(0.01));
        assertThat(obs.account().reservedCash()).isZero();   // MARKET buy reservation fully released
        assertThat(obs.openOrders()).isEmpty();
    }

    @Test
    void accountRulesMatchTheRealPlatform() {
        BacktestSession s = session(7, 100);

        var obs = s.step(List.of(
                sell("MARKET", 5, null),                  // nothing to sell
                buy("LIMIT", 10_000, 189.0),               // ~1.9M > 100k cash
                buy("LIMIT", 1, null),                     // limit without price
                new BacktestSession.Action("BUY", "NOPE", "MARKET", 1.0, null, null)), 1);

        assertThat(obs.rejected()).extracting(BacktestSession.Rejected::index).containsExactly(0, 1, 2, 3);
        assertThat(obs.rejected().get(0).reason()).contains("short selling");
        assertThat(obs.rejected().get(1).reason()).contains("Insufficient available cash");
        assertThat(obs.account().cash()).isEqualTo(100_000);
    }

    @Test
    void restingLimitReservesCashAndCancelReleasesIt() {
        BacktestSession s = session(7, 100);
        var obs = s.step(List.of(buy("LIMIT", 10, 100.0)), 1);   // far below the market: rests
        String id = obs.placed().get(0).orderId();
        assertThat(obs.openOrders()).singleElement().satisfies(o -> assertThat(o.orderId()).isEqualTo(id));
        assertThat(obs.account().reservedCash()).isEqualTo(1000);
        assertThat(obs.account().availableCash()).isEqualTo(99_000);

        obs = s.step(List.of(new BacktestSession.Action("CANCEL", null, null, null, null, id)), 1);

        assertThat(obs.closed()).singleElement().satisfies(c -> assertThat(c.orderId()).isEqualTo(id));
        assertThat(obs.openOrders()).isEmpty();
        assertThat(obs.account().reservedCash()).isZero();
    }

    @Test
    void roundTripBooksRealizedPnlAndCountsTheSell() {
        BacktestSession s = session(7, 2000);
        s.step(List.of(buy("MARKET", 20, null)), 500);
        var obs = s.step(List.of(sell("MARKET", 20, null)), 1);

        assertThat(obs.account().positions()).doesNotContainKey("AAPL");
        BacktestMetrics m = s.metrics();
        assertThat(m.winningSells() + m.losingSells()).isGreaterThan(0);
        assertThat(m.realizedPnl()).isEqualTo(obs.account().realizedPnl());
        assertThat(m.finalEquity()).isCloseTo(100_000 + m.realizedPnl(), offset(0.02));   // flat: equity = cash
    }

    @Test
    void sameSeedAndSameActionsGiveIdenticalResults() {
        BacktestSession a = session(42, 3000);
        BacktestSession b = session(42, 3000);
        for (BacktestSession s : List.of(a, b)) {
            s.step(List.of(buy("MARKET", 30, null)), 1000);
            s.step(List.of(sell("LIMIT", 10, 300.0)), 1000);   // rests above the market
            s.step(List.of(sell("MARKET", 20, null)), 1000);
        }
        BacktestMetrics ma = a.metrics();
        BacktestMetrics mb = b.metrics();
        assertThat(ma.equityCurve()).isEqualTo(mb.equityCurve());
        assertThat(ma.finalEquity()).isEqualTo(mb.finalEquity());
        assertThat(a.peek().markets().get("AAPL").last()).isEqualTo(b.peek().markets().get("AAPL").last());
    }

    @Test
    void differentSeedsGiveDifferentMarkets() {
        BacktestSession a = session(1, 2000);
        BacktestSession b = session(2, 2000);
        a.step(List.of(), 2000);
        b.step(List.of(), 2000);
        assertThat(a.peek().markets().get("AAPL").last()).isNotEqualTo(b.peek().markets().get("AAPL").last());
    }

    @Test
    void finishesAfterTheRequestedTicksAndRefusesMoreOrders() {
        BacktestSession s = session(7, 50);
        var obs = s.step(List.of(), 1_000);   // asks for more than remains
        assertThat(obs.done()).isTrue();
        assertThat(obs.tick()).isEqualTo(50);
        assertThat(obs.timeSeconds()).isEqualTo(12.5);

        obs = s.step(List.of(buy("MARKET", 1, null)), 1);
        assertThat(obs.rejected()).singleElement().satisfies(r -> assertThat(r.reason()).contains("finished"));
        assertThat(obs.tick()).isEqualTo(50);
    }

    @Test
    void anHourOfMarketRunsQuickly() {
        BacktestSession s = session(3, 14_400);   // one simulated hour
        long start = System.nanoTime();
        s.step(List.of(), 14_400);
        double seconds = (System.nanoTime() - start) / 1e9;
        BacktestMetrics m = s.metrics();
        assertThat(m.simulatedMinutes()).isEqualTo(60);
        assertThat(m.equityCurve().size()).isLessThanOrEqualTo(BacktestMetrics.MAX_CURVE_POINTS);
        assertThat(seconds).as("1 simulated hour took %.1fs", seconds).isLessThan(30);
        System.out.printf("one simulated hour (14,400 ticks, 21 agents, 2 symbols) ran in %.2fs%n", seconds);
    }
}
