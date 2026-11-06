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

    // ---------------------------------------------------------------- Phase 4c: order types

    private static BacktestSession.Action stop(String op, String type, double qty, Double price, double stopPrice) {
        return new BacktestSession.Action(op, "AAPL", type, qty, price, null, stopPrice);
    }

    @Test
    void stopLossWaitsHiddenAndCanBeCancelled() {
        BacktestSession s = session(7, 100);
        s.step(List.of(buy("MARKET", 10, null)), 1);
        double last = s.peek().markets().get("AAPL").last();

        var obs = s.step(List.of(stop("SELL", "STOP", 10, null, Math.floor(last * 0.95))), 1);   // 5% below
        String id = obs.placed().get(0).orderId();
        assertThat(obs.openOrders()).singleElement().satisfies(o -> {
            assertThat(o.type()).isEqualTo("STOP");
            assertThat(o.stopPrice()).isEqualTo(Math.floor(last * 0.95));
        });
        assertThat(obs.account().positions().get("AAPL").available()).isZero();   // shares held for it

        obs = s.step(List.of(new BacktestSession.Action("CANCEL", null, null, null, null, id)), 1);
        assertThat(obs.closed()).singleElement().satisfies(c -> assertThat(c.orderId()).isEqualTo(id));
        assertThat(obs.account().positions().get("AAPL").available()).isEqualTo(10);
    }

    @Test
    void buyStopAlreadyThroughItsPriceFiresAsAMarketOrder() {
        BacktestSession s = session(7, 100);
        double last = s.peek().markets().get("AAPL").last();
        var obs = s.step(List.of(stop("BUY", "STOP", 5, null, Math.floor(last * 0.99))), 1);

        assertThat(obs.rejected()).isEmpty();
        assertThat(obs.fills()).isNotEmpty();
        assertThat(obs.account().positions().get("AAPL").quantity()).isEqualTo(5);
        assertThat(obs.account().reservedCash()).isZero();
    }

    @Test
    void fokFillsCompletelyOrNotAtAll() {
        BacktestSession s = session(7, 100);
        double ask = s.peek().markets().get("AAPL").ask();

        var big = s.step(List.of(buy("FOK", 100_000_000, ask)), 1);
        assertThat(big.rejected()).singleElement().satisfies(r -> assertThat(r.reason()).contains("Insufficient"));

        var tooMuch = s.step(List.of(buy("FOK", 400, ask)), 1);   // more than is offered at the ask
        assertThat(tooMuch.fills()).isEmpty();
        assertThat(tooMuch.closed()).singleElement().satisfies(c -> assertThat(c.reason()).contains("FOK"));
        assertThat(tooMuch.account().reservedCash()).isZero();

        double ask2 = s.peek().markets().get("AAPL").ask();
        var one = s.step(List.of(buy("FOK", 1, ask2)), 1);
        assertThat(one.fills()).singleElement().satisfies(f -> assertThat(f.quantity()).isEqualTo(1));
    }

    @Test
    void stopOrdersNeedAStopPrice() {
        var obs = session(7, 100).step(List.of(buy("STOP", 1, null)), 1);
        assertThat(obs.rejected()).singleElement().satisfies(r -> assertThat(r.reason()).contains("stopPrice"));
    }

    // ---------------------------------------------------------------- Phase 4b: auctions

    @Test
    void theMarketOpensWithAnAuctionDuringTheWarmup() {
        var aapl = session(7, 100).peek().markets().get("AAPL");
        assertThat(aapl.phase()).isEqualTo("CONTINUOUS");   // 240 warm-up ticks = 60 s > 30 s auction
        assertThat(aapl.last()).isNotNull();                 // the opening auction traded
    }

    @Test
    void withoutWarmupTheStrategyMeetsTheOpeningAuction() {
        BacktestSession s = new BacktestSession("t", PROPS, 7, 400, 4, 100_000);
        assertThat(s.peek().markets().get("AAPL").phase()).isEqualTo("OPENING_AUCTION");

        var obs = s.step(List.of(buy("MARKET", 1, null)), 1);
        assertThat(obs.closed()).singleElement().satisfies(c ->
                assertThat(c.reason()).contains("opening auction").contains("only LIMIT"));
        assertThat(obs.account().reservedCash()).isZero();

        obs = s.step(List.of(), 130);   // past the 30 s (120 ticks) auction
        assertThat(obs.markets().get("AAPL").phase()).isEqualTo("CONTINUOUS");
        assertThat(obs.markets().get("AAPL").last()).isNotNull();
    }

    @Test
    void limitOrderInTheOpeningAuctionFillsAtTheUncrossPrice() {
        BacktestSession s = new BacktestSession("t", PROPS, 7, 400, 4, 100_000);
        // a generous bid: it crosses the market makers' offers and trades when the auction ends
        var obs = s.step(List.of(buy("LIMIT", 5, 199.0)), 1);
        assertThat(obs.openOrders()).hasSize(1);
        assertThat(obs.fills()).isEmpty();

        obs = s.step(List.of(), 130);
        assertThat(obs.fills()).isNotEmpty();
        double last = obs.fills().get(0).price();
        assertThat(obs.fills()).allSatisfy(f -> assertThat(f.price()).isEqualTo(last));   // one price for all
        assertThat(obs.fills()).allSatisfy(f ->
                assertThat(f.fee()).isCloseTo(f.quantity() * f.price() * 0.0002, offset(0.0001)));   // maker rate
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
        double fees = obs.fills().stream().mapToDouble(BacktestSession.FillReport::fee).sum();
        assertThat(obs.account().cash()).isCloseTo(100_000 - cost - fees, offset(0.01));
        assertThat(obs.account().reservedCash()).isZero();   // MARKET buy reservation fully released
        assertThat(obs.openOrders()).isEmpty();
    }

    // ---------------------------------------------------------------- Phase 4a: fees and rules

    @Test
    void takerPaysTheTakerFeeOnEveryFill() {
        BacktestSession s = session(7, 100);
        var obs = s.step(List.of(buy("MARKET", 10, null)), 1);

        for (var f : obs.fills()) {
            assertThat(f.fee()).isCloseTo(f.quantity() * f.price() * 0.001, offset(0.0001));
        }
        double fees = obs.fills().stream().mapToDouble(BacktestSession.FillReport::fee).sum();
        assertThat(fees).isPositive();
        assertThat(obs.account().feesPaid()).isCloseTo(fees, offset(0.01));
        assertThat(obs.account().realizedPnl()).isCloseTo(-fees, offset(0.01));
        assertThat(s.metrics().feesPaid()).isCloseTo(fees, offset(0.01));
    }

    @Test
    void restingOrderPaysTheLowerMakerFee() {
        BacktestSession s = session(7, 2_000);
        double bid = s.peek().markets().get("AAPL").bid();
        // join the best bid and wait for a seller to hit it
        var obs = s.step(List.of(buy("LIMIT", 5, bid)), 2_000);

        var fills = obs.fills();
        assertThat(fills).as("a simulated seller trades against our bid within 500 s").isNotEmpty();
        assertThat(fills).allSatisfy(f ->
                assertThat(f.fee()).isCloseTo(f.quantity() * f.price() * 0.0002, offset(0.0001)));
    }

    @Test
    void sameSeedWithoutFeesEndsWithMoreCash() {
        BacktestService service = new BacktestService(PROPS);
        var withFees = service.create(new BacktestService.CreateRequest(100, 240, 7L, 100_000.0, null));
        var noFees = service.create(new BacktestService.CreateRequest(100, 240, 7L, 100_000.0, false));

        var a = withFees.step(List.of(buy("MARKET", 50, null)), 1);
        var b = noFees.step(List.of(buy("MARKET", 50, null)), 1);

        assertThat(b.account().feesPaid()).isZero();
        assertThat(a.account().feesPaid()).isPositive();
        assertThat(b.account().cash() - a.account().cash()).isCloseTo(a.account().feesPaid(), offset(0.01));
    }

    @Test
    void limitFarFromTheLastTradeIsRejectedByThePriceBand() {
        BacktestSession s = session(7, 100);
        double last = s.peek().markets().get("AAPL").last();
        var obs = s.step(List.of(buy("LIMIT", 1, Math.floor(last * 0.8))), 1);   // 20% below

        assertThat(obs.closed()).singleElement().satisfies(c ->
                assertThat(c.reason()).contains("more than 10%"));
        assertThat(obs.account().reservedCash()).isZero();
        assertThat(obs.openOrders()).isEmpty();
    }

    @Test
    void marketBuyReservationCoversTheFee() {
        BacktestSession s = session(7, 100);
        // spend almost everything: the reservation includes price + 10% and the 0.10% taker fee
        double ask = s.peek().markets().get("AAPL").ask();
        double qty = Math.floor(100_000 / (ask * 1.10 * 1.001));
        var obs = s.step(List.of(buy("MARKET", qty, null)), 1);

        assertThat(obs.rejected()).isEmpty();
        assertThat(obs.account().cash()).isGreaterThanOrEqualTo(0);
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
        // 5% below the bid: inside the ±10% price band, too low to trade, so it rests
        double price = Math.floor(s.peek().markets().get("AAPL").bid() * 0.95);
        var obs = s.step(List.of(buy("LIMIT", 10, price)), 1);
        String id = obs.placed().get(0).orderId();
        assertThat(obs.openOrders()).singleElement().satisfies(o -> assertThat(o.orderId()).isEqualTo(id));
        double reserved = price * 10 * 1.001;   // limit x qty + the worst-case 0.10% taker fee
        assertThat(obs.account().reservedCash()).isCloseTo(reserved, offset(0.01));
        assertThat(obs.account().availableCash()).isCloseTo(100_000 - reserved, offset(0.01));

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
