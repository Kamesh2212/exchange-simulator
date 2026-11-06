package tradeexchange.exchangeservice.matching;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderStatus;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;
import tradeexchange.exchangeservice.domain.Order;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.domain.Trade;
import tradeexchange.exchangeservice.orderbook.OrderBook;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.rules.MarketRules;
import tradeexchange.exchangeservice.rules.SessionRules;
import tradeexchange.exchangeservice.rules.TradingPhase;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** Opening auctions, the uncross price, circuit breakers and halts — on a controllable clock. */
class AuctionAndBreakerTest {

    private static final String SYM = "AAPL";

    private final AtomicLong clock = new AtomicLong(1_000_000);
    private MatchingEngine engine;
    private int nextId;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(),
                MarketRules.DEFAULT, SessionRules.DEFAULT, clock::get);
        nextId = 0;
    }

    private Order order(OrderSide side, OrderType type, TimeInForce tif, String price, String qty) {
        Order o = new Order();
        o.setOrderId("O" + (++nextId));
        o.setClientId("C" + nextId);
        o.setInstrumentId(SYM);
        o.setSide(side);
        o.setType(type);
        o.setTimeInForce(tif);
        o.setPrice(price == null ? null : new BigDecimal(price));
        o.setQuantity(new BigDecimal(qty));
        o.setRemainingQty(new BigDecimal(qty));
        return o;
    }

    private MatchResult limit(OrderSide side, String price, String qty) {
        return engine.process(order(side, OrderType.LIMIT, TimeInForce.GTC, price, qty));
    }

    private MatchResult market(OrderSide side, String qty) {
        return engine.process(order(side, OrderType.MARKET, TimeInForce.DAY, null, qty));
    }

    private OrderBook book() {
        return engine.getBook(SYM);
    }

    private void advance(long ms) {
        clock.addAndGet(ms);
    }

    /** Skips the opening auction with one trade at {@code price}, leaving continuous trading. */
    private void openAt(String price) {
        limit(OrderSide.SELL, price, "1");
        limit(OrderSide.BUY, price, "1");
        advance(30_000);
        assertThat(engine.onTime(clock.get())).singleElement()
                .satisfies(r -> assertThat(r.price()).isEqualByComparingTo(price));
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
    }

    // ---------- opening auction ----------

    @Test
    void newInstrumentStartsInItsOpeningAuction() {
        MatchResult r = limit(OrderSide.BUY, "100", "10");
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(book().getPhase()).isEqualTo(TradingPhase.OPENING_AUCTION);
        assertThat(book().getPhaseEndsAt()).isEqualTo(clock.get() + 30_000);
    }

    @Test
    void crossingLimitOrdersDoNotTradeDuringTheAuction() {
        limit(OrderSide.SELL, "99", "10");
        MatchResult buy = limit(OrderSide.BUY, "101", "10");

        assertThat(buy.getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(buy.hasTraded()).isFalse();
        assertThat(book().getBestBidPrice()).isEqualByComparingTo("101");   // the book is crossed for now
        assertThat(book().getBestAskPrice()).isEqualByComparingTo("99");
    }

    @Test
    void ordersThatMustTradeAtOnceAreRejectedDuringTheAuction() {
        limit(OrderSide.SELL, "99", "10");

        MatchResult mkt = market(OrderSide.BUY, "5");
        MatchResult ioc = engine.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.IOC, "100", "5"));
        MatchResult fok = engine.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.FOK, "100", "5"));

        for (MatchResult r : List.of(mkt, ioc, fok)) {
            assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
            assertThat(r.getRejectReason()).contains("opening auction for another 30 s").contains("only LIMIT");
        }
        assertThat(book().getOrderCount()).isEqualTo(1);
    }

    @Test
    void auctionDoesNotEndBeforeItsTime() {
        limit(OrderSide.SELL, "99", "10");
        limit(OrderSide.BUY, "101", "10");
        advance(29_999);
        assertThat(engine.onTime(clock.get())).isEmpty();
        assertThat(book().getPhase()).isEqualTo(TradingPhase.OPENING_AUCTION);
    }

    @Test
    void uncrossTradesEverythingPossibleAtOnePrice() {
        limit(OrderSide.BUY, "101", "10");
        limit(OrderSide.BUY, "100", "10");
        limit(OrderSide.SELL, "99", "5");
        limit(OrderSide.SELL, "100", "10");
        limit(OrderSide.SELL, "102", "10");
        // at 100: buyers 20, sellers 15 -> 15 shares, the most possible
        assertThat(engine.indicative(SYM)).isEqualTo(new Uncross(new BigDecimal("100"), new BigDecimal("15")));

        advance(30_000);
        AuctionResult r = engine.onTime(clock.get()).get(0);

        assertThat(r.ended()).isEqualTo(TradingPhase.OPENING_AUCTION);
        assertThat(r.price()).isEqualByComparingTo("100");
        assertThat(r.volume()).isEqualByComparingTo("15");
        assertThat(r.trades()).allSatisfy(t -> assertThat(t.getExecutionPrice()).isEqualByComparingTo("100"));
        assertThat(r.trades().stream().map(Trade::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("15");
        // the book is no longer crossed: 5 left bid at 100, 10 offered at 102
        assertThat(book().getBestBidPrice()).isEqualByComparingTo("100");
        assertThat(book().getBestAskPrice()).isEqualByComparingTo("102");
        assertThat(book().getLastTradePrice()).isEqualByComparingTo("100");
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
        assertThat(engine.indicative(SYM)).isNull();
    }

    @Test
    void buyersAreFilledInPriceThenTimePriority() {
        limit(OrderSide.BUY, "100", "5");    // O1: lower price
        limit(OrderSide.BUY, "101", "5");    // O2: best price
        limit(OrderSide.BUY, "101", "5");    // O3: same price, later
        limit(OrderSide.SELL, "100", "8");

        advance(30_000);
        AuctionResult r = engine.onTime(clock.get()).get(0);

        assertThat(r.trades()).extracting(t -> t.getTaker().orderId()).containsExactly("O2", "O3");
        assertThat(r.trades().get(1).getQuantity()).isEqualByComparingTo("3");
    }

    @Test
    void bothSidesOfAnAuctionTradePayTheMakerFee() {
        limit(OrderSide.SELL, "100", "10");
        limit(OrderSide.BUY, "100", "10");
        advance(30_000);
        Trade t = engine.onTime(clock.get()).get(0).trades().get(0);
        assertThat(t.getTaker().fee()).isEqualByComparingTo("0.2000");   // 1000 * 0.02%
        assertThat(t.getMaker().fee()).isEqualByComparingTo("0.2000");
        assertThat(t.getTaker().isFullyFilled()).isTrue();
        assertThat(t.getMaker().isFullyFilled()).isTrue();
    }

    @Test
    void equalVolumesAreSettledBySmallestImbalanceThenClosestToTheLastTrade() {
        // imbalance: at 100 buyers 10 / sellers 10; at 101 buyers 10 / sellers 20 -> 100 wins
        limit(OrderSide.BUY, "102", "10");
        limit(OrderSide.SELL, "100", "10");
        limit(OrderSide.SELL, "101", "10");
        assertThat(engine.indicative(SYM).price()).isEqualByComparingTo("100");
    }

    @Test
    void auctionWithNothingCrossingJustOpensTheMarket() {
        limit(OrderSide.BUY, "99", "10");
        limit(OrderSide.SELL, "101", "10");
        advance(30_000);
        AuctionResult r = engine.onTime(clock.get()).get(0);
        assertThat(r.hasTraded()).isFalse();
        assertThat(r.price()).isNull();
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
        assertThat(book().getOrderCount()).isEqualTo(2);
    }

    @Test
    void afterTheAuctionOrdersMatchContinuously() {
        openAt("100");
        limit(OrderSide.SELL, "100.50", "5");
        MatchResult buy = market(OrderSide.BUY, "5");
        assertThat(buy.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
    }

    @Test
    void cancelsWorkDuringTheAuction() {
        limit(OrderSide.BUY, "100", "10");
        assertThat(engine.cancel("O1", SYM)).isPresent();
        assertThat(book().getOrderCount()).isZero();
    }

    @Test
    void withoutSessionRulesTradingIsContinuousFromTheStart() {
        MatchingEngine plain = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(), MarketRules.DEFAULT);
        plain.process(order(OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "100", "1"));
        MatchResult r = plain.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "100", "1"));
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(plain.getBook(SYM).getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
    }

    // ---------- circuit breaker ----------

    @Test
    void aFivePercentMoveWithinAMinuteHaltsTrading() {
        openAt("100");
        advance(10_000);
        limit(OrderSide.SELL, "105", "1");
        MatchResult r = limit(OrderSide.BUY, "105", "1");   // 100 -> 105 = +5%

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.FILLED);   // the trade that moved it stands
        assertThat(book().getPhase()).isEqualTo(TradingPhase.HALTED);
        assertThat(book().getPhaseReason()).contains("price moved 5.0% within 60 s, 100 to 105");
        assertThat(book().getPhaseEndsAt()).isEqualTo(clock.get() + 120_000);
    }

    @Test
    void smallerMovesDoNotHalt() {
        openAt("100");
        limit(OrderSide.SELL, "104.99", "1");
        limit(OrderSide.BUY, "104.99", "1");
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
    }

    @Test
    void movesSpreadOverMoreThanTheWindowDoNotHalt() {
        openAt("100");
        advance(40_000);
        limit(OrderSide.SELL, "103", "1");
        limit(OrderSide.BUY, "103", "1");
        advance(40_000);   // the 100 trade is now 80 s old
        limit(OrderSide.SELL, "106", "1");
        limit(OrderSide.BUY, "106", "1");   // 106 vs 103 within the window = 2.9%
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
    }

    @Test
    void fallsTripTheBreakerToo() {
        openAt("100");
        limit(OrderSide.BUY, "95", "1");
        limit(OrderSide.SELL, "95", "1");
        assertThat(book().getPhase()).isEqualTo(TradingPhase.HALTED);
    }

    @Test
    void duringAHaltOrdersRestAndMarketOrdersAreRejectedWithTheReason() {
        openAt("100");
        limit(OrderSide.SELL, "105", "1");
        limit(OrderSide.BUY, "105", "1");

        MatchResult resting = limit(OrderSide.BUY, "106", "5");
        limit(OrderSide.SELL, "104", "5");   // would cross — but not while halted
        MatchResult mkt = market(OrderSide.SELL, "1");

        assertThat(resting.getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(book().getOrderCount()).isEqualTo(2);
        assertThat(mkt.getRejectReason()).contains("is halted (price moved 5.0%").contains("for another 120 s");
    }

    @Test
    void haltEndsWithAnAuctionAtOnePrice() {
        openAt("100");
        limit(OrderSide.SELL, "105", "1");
        limit(OrderSide.BUY, "105", "1");
        limit(OrderSide.BUY, "106", "5");
        limit(OrderSide.SELL, "104", "5");

        advance(120_000);
        AuctionResult r = engine.onTime(clock.get()).get(0);

        assertThat(r.ended()).isEqualTo(TradingPhase.HALTED);
        // 104 and 106 both trade 5 with no imbalance; 105 (the last trade) is not a limit,
        // so the tie goes to the one closer to it — equal — then the lower price
        assertThat(r.price()).isEqualByComparingTo("104");
        assertThat(r.volume()).isEqualByComparingTo("5");
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
        assertThat(book().getPhaseReason()).isNull();
    }

    @Test
    void theReopeningPriceStartsAFreshBreakerWindow() {
        openAt("100");
        limit(OrderSide.SELL, "105", "1");
        limit(OrderSide.BUY, "105", "1");
        advance(120_000);
        engine.onTime(clock.get());
        // trading resumes; 105 -> 108 is under 5% from the reopening, so no new halt
        limit(OrderSide.SELL, "108", "1");
        limit(OrderSide.BUY, "108", "1");
        assertThat(book().getPhase()).isEqualTo(TradingPhase.CONTINUOUS);
    }

    @Test
    void fokIsNeverCutShortByTheBreaker() {
        openAt("100");
        limit(OrderSide.SELL, "102", "5");
        limit(OrderSide.SELL, "106", "5");
        MatchResult fok = engine.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.FOK, "106", "10"));
        assertThat(fok.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(book().getPhase()).isEqualTo(TradingPhase.HALTED);   // halts after, not during
    }
}
