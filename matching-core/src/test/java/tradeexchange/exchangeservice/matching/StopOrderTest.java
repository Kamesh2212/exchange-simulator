package tradeexchange.exchangeservice.matching;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderStatus;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.rules.MarketRules;
import tradeexchange.exchangeservice.rules.SessionRules;
import tradeexchange.exchangeservice.rules.TradingPhase;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** STOP and STOP_LIMIT orders: hidden until a trade reaches the stop, then MARKET / LIMIT. */
class StopOrderTest {

    private static final String SYM = "AAPL";

    private final AtomicLong clock = new AtomicLong(1_000_000);
    private MatchingEngine engine;
    private int nextId;

    @BeforeEach
    void setUp() {
        // no opening auction, so trading is continuous from the first order; breaker on
        engine = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(), MarketRules.DEFAULT,
                new SessionRules(0, new BigDecimal("0.05"), 60_000, 120_000), clock::get);
        nextId = 0;
        trade("100");
    }

    private Order order(OrderSide side, OrderType type, String price, String stop, String qty) {
        Order o = new Order();
        o.setOrderId("O" + (++nextId));
        o.setClientId("C" + nextId);
        o.setInstrumentId(SYM);
        o.setSide(side);
        o.setType(type);
        o.setTimeInForce(TimeInForce.GTC);
        o.setPrice(price == null ? null : new BigDecimal(price));
        o.setStopPrice(stop == null ? null : new BigDecimal(stop));
        o.setQuantity(new BigDecimal(qty));
        o.setRemainingQty(new BigDecimal(qty));
        return o;
    }

    private MatchResult limit(OrderSide side, String price, String qty) {
        return engine.process(order(side, OrderType.LIMIT, price, null, qty));
    }

    private MatchResult stop(OrderSide side, String stop, String qty) {
        return engine.process(order(side, OrderType.STOP, null, stop, qty));
    }

    private MatchResult stopLimit(OrderSide side, String stop, String price, String qty) {
        return engine.process(order(side, OrderType.STOP_LIMIT, price, stop, qty));
    }

    /** A 1-share trade at {@code price}. */
    private MatchResult trade(String price) {
        limit(OrderSide.SELL, price, "1");
        return limit(OrderSide.BUY, price, "1");
    }

    private OrderBook book() {
        return engine.getBook(SYM);
    }

    @Test
    void stopWaitsHiddenFromTheBook() {
        MatchResult r = stop(OrderSide.SELL, "98", "10");
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(book().hasStop("O3")).isTrue();
        assertThat(book().getOrderCount()).isZero();     // not in the visible book
        assertThat(book().getBestAskPrice()).isNull();
    }

    @Test
    void sellStopFiresAsAMarketOrderWhenATradeReachesIt() {
        limit(OrderSide.BUY, "97.50", "20");             // liquidity below
        stop(OrderSide.SELL, "98", "10");                // O4: stop-loss at 98

        MatchResult tick = trade("99");                   // not low enough
        assertThat(tick.getTriggered()).isEmpty();
        MatchResult drop = trade("98");                   // reaches the stop

        assertThat(drop.getTriggered()).singleElement().satisfies(fired -> {
            assertThat(fired.getOrder().getOrderId()).isEqualTo("O4");
            assertThat(fired.getOrder().getType()).isEqualTo(OrderType.MARKET);
            assertThat(fired.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
            assertThat(fired.getTrades().get(0).getExecutionPrice()).isEqualByComparingTo("97.50");
        });
        assertThat(book().hasStop("O4")).isFalse();
    }

    @Test
    void buyStopFiresWhenATradeReachesItFromBelow() {
        limit(OrderSide.SELL, "102.50", "20");
        stop(OrderSide.BUY, "102", "5");
        MatchResult up = trade("102");
        assertThat(up.getTriggered()).singleElement()
                .satisfies(f -> assertThat(f.getFinalStatus()).isEqualTo(OrderStatus.FILLED));
    }

    @Test
    void stopLimitBecomesALimitOrderThatCanRest() {
        stopLimit(OrderSide.SELL, "98", "97.80", "10");   // O3
        MatchResult drop = trade("98");                    // nobody bids 97.80 or more: it rests

        assertThat(drop.getTriggered()).singleElement().satisfies(f -> {
            assertThat(f.getOrder().getType()).isEqualTo(OrderType.LIMIT);
            assertThat(f.getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        });
        assertThat(book().getBestAskPrice()).isEqualByComparingTo("97.80");
        assertThat(book().getEntry("O3")).isNotNull();
    }

    @Test
    void stopAlreadyThroughItsPriceFiresImmediately() {
        limit(OrderSide.SELL, "100.50", "10");
        MatchResult r = stop(OrderSide.BUY, "99", "5");   // last trade 100 is already above 99
        assertThat(r.getOrder().getType()).isEqualTo(OrderType.MARKET);
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(book().stops()).isEmpty();
    }

    @Test
    void stopsCascadeOldestFirst() {
        limit(OrderSide.BUY, "97.90", "10");
        limit(OrderSide.BUY, "96.90", "10");
        stop(OrderSide.SELL, "98", "10");    // O5: fires at 98, sells at 97.90
        stop(OrderSide.SELL, "97.90", "10"); // O6: that trade at 97.90 sets this one off, sells at 96.90
        stop(OrderSide.SELL, "90", "10");    // O7: far away, stays

        MatchResult drop = trade("98");

        assertThat(drop.getTriggered()).extracting(r -> r.getOrder().getOrderId()).containsExactly("O5", "O6");
        assertThat(drop.getTriggered().get(1).getTrades().get(0).getExecutionPrice()).isEqualByComparingTo("96.90");
        assertThat(book().stops()).extracting(Order::getOrderId).containsExactly("O7");
    }

    @Test
    void waitingStopsCanBeCancelled() {
        stop(OrderSide.SELL, "98", "10");
        assertThat(engine.cancel("O3", SYM)).isPresent()
                .get().satisfies(e -> assertThat(e.side).isEqualTo(OrderSide.SELL));
        assertThat(book().stops()).isEmpty();
        assertThat(trade("98").getTriggered()).isEmpty();
    }

    @Test
    void stopsNeedAValidStopPrice() {
        assertThat(engine.process(order(OrderSide.SELL, OrderType.STOP, null, null, "1")).getRejectReason())
                .contains("need a stop price");
        assertThat(stop(OrderSide.SELL, "98.005", "1").getRejectReason()).contains("tick size");
        assertThat(engine.process(order(OrderSide.SELL, OrderType.STOP_LIMIT, null, "98", "1")).getRejectReason())
                .contains("need a limit price");
    }

    @Test
    void stopLimitPriceIsBandCheckedWhenItFiresNotWhenPlaced() {
        // 85 is outside the band today (last 100), but by the time it fires the price may be there
        MatchResult r = stopLimit(OrderSide.SELL, "98", "85", "1");
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        MatchResult fired = trade("98").getTriggered().get(0);
        assertThat(fired.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(fired.getRejectReason()).contains("more than 10%");
    }

    @Test
    void stopsWaitThroughAHaltAndCanFireOnTheReopeningPrice() {
        limit(OrderSide.BUY, "95", "1");
        stop(OrderSide.SELL, "94", "3");                   // O4
        limit(OrderSide.SELL, "95", "1");                  // 100 -> 95: -5% halts trading
        assertThat(book().getPhase()).isEqualTo(TradingPhase.HALTED);
        assertThat(book().hasStop("O4")).isTrue();         // not fired by the halting trade (95 > 94)

        limit(OrderSide.BUY, "93", "2");                   // reopening auction: 93 x 1
        limit(OrderSide.SELL, "93", "1");
        clock.addAndGet(120_000);
        AuctionResult auction = engine.onTime(clock.get()).get(0);

        assertThat(auction.price()).isEqualByComparingTo("93");
        assertThat(auction.triggered()).singleElement().satisfies(f -> {
            assertThat(f.getOrder().getOrderId()).isEqualTo("O4");
            assertThat(f.getTrades()).isNotEmpty();        // sold into the remaining 93 bid
        });
    }
}
