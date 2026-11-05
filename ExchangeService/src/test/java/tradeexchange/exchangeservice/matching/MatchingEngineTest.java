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

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure unit tests for the matching core — no Spring context, no Kafka/DB/FIX. */
class MatchingEngineTest {

    private static final String SYM = "AAPL";

    private MatchingEngine engine;
    private int nextId;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator());
        nextId = 0;
    }

    // ---------- helpers ----------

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

    private OrderBook book() {
        return engine.getBook(SYM);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    // ---------- basic limit matching ----------

    @Test
    void nonCrossingLimitOrdersRestInBook() {
        assertThat(limit(OrderSide.BUY, "99", "10").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(limit(OrderSide.SELL, "101", "10").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);

        assertThat(book().getBestBidPrice()).isEqualByComparingTo("99");
        assertThat(book().getBestAskPrice()).isEqualByComparingTo("101");
        assertThat(book().getOrderCount()).isEqualTo(2);
    }

    @Test
    void crossingOrderTradesAtMakerPrice() {
        limit(OrderSide.SELL, "100", "10");
        MatchResult r = limit(OrderSide.BUY, "105", "10");

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(r.getTrades()).hasSize(1);
        Trade t = r.getTrades().get(0);
        assertThat(t.getExecutionPrice()).isEqualByComparingTo("100");
        assertThat(t.getQuantity()).isEqualByComparingTo("10");
        assertThat(t.getAggressorSide()).isEqualTo(OrderSide.BUY);
        assertThat(book().getOrderCount()).isZero();
        assertThat(book().getBestAskPrice()).isNull();
    }

    @Test
    void priceTimePriorityAcrossLevelsAndWithinLevel() {
        limit(OrderSide.SELL, "101", "5");   // O1
        limit(OrderSide.SELL, "100", "5");   // O2 — better price
        limit(OrderSide.SELL, "100", "5");   // O3 — same price, later

        MatchResult r = limit(OrderSide.BUY, "101", "12");

        assertThat(r.getTrades()).extracting(Trade::getMakerOrderId).containsExactly("O2", "O3", "O1");
        assertThat(r.getTrades()).extracting(Trade::getQuantity)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(bd("5"), bd("5"), bd("2"));
        // O1 partially filled, still resting with 3 left
        assertThat(book().getEntry("O1").getRemainingQty()).isEqualByComparingTo("3");
        assertThat(book().getBestAsk().getTotalQuantity()).isEqualByComparingTo("3");
    }

    @Test
    void partialFillRestsRemainder() {
        limit(OrderSide.SELL, "100", "4");
        MatchResult r = limit(OrderSide.BUY, "100", "10");

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.PARTIAL_FILL);
        assertThat(book().getBestBidPrice()).isEqualByComparingTo("100");
        assertThat(book().getBestBid().getTotalQuantity()).isEqualByComparingTo("6");
    }

    // ---------- regression: filled makers must leave the order index ----------

    @Test
    void filledMakerIsRemovedFromIndexEvenWhenLevelStillHasOrders() {
        limit(OrderSide.SELL, "100", "5");   // O1
        limit(OrderSide.SELL, "100", "5");   // O2 — same level, keeps level alive

        limit(OrderSide.BUY, "100", "5");    // fully fills O1 only

        assertThat(book().getEntry("O1")).as("filled maker must not linger in index").isNull();
        assertThat(book().getEntry("O2")).isNotNull();
        assertThat(book().getOrderCount()).isEqualTo(1);
    }

    @Test
    void cancellingAnAlreadyFilledOrderDoesNotCorruptLevel() {
        limit(OrderSide.SELL, "100", "5");   // O1
        limit(OrderSide.SELL, "100", "5");   // O2
        limit(OrderSide.BUY, "100", "5");    // fills O1

        engine.cancel("O1", SYM);

        assertThat(book().getBestAsk().getTotalQuantity()).isEqualByComparingTo("5");
        assertThat(book().getEntry("O2")).isNotNull();
    }

    @Test
    void cancelRemovesRestingOrderAndEmptyLevel() {
        limit(OrderSide.BUY, "99", "10");    // O1
        engine.cancel("O1", SYM);

        assertThat(book().getBestBid()).isNull();
        assertThat(book().getOrderCount()).isZero();
    }

    @Test
    void cancelReturnsEntryWithFillStateForPartiallyFilledOrder() {
        limit(OrderSide.SELL, "100", "10");   // O1 rests
        limit(OrderSide.BUY, "100", "4");     // fills 4 of O1

        var cancelled = engine.cancel("O1", SYM);

        assertThat(cancelled).isPresent();
        assertThat(cancelled.get().getCumQty()).isEqualByComparingTo("4");
        assertThat(cancelled.get().getRemainingQty()).isEqualByComparingTo("6");
        assertThat(book().getBestAsk()).isNull();
    }

    @Test
    void cancelOfUnknownOrFilledOrderReturnsEmpty() {
        limit(OrderSide.SELL, "100", "5");    // O1
        limit(OrderSide.BUY, "100", "5");     // fills O1 completely

        assertThat(engine.cancel("O1", SYM)).isEmpty();
        assertThat(engine.cancel("nope", SYM)).isEmpty();
        assertThat(engine.cancel("O1", "UNKNOWN-SYMBOL")).isEmpty();
    }

    @Test
    void iocPartialFillFlagsRemainderCancelled() {
        limit(OrderSide.SELL, "100", "4");
        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.IOC, "100", "10"));

        assertThat(r.isRemainderCancelled()).isTrue();
    }

    @Test
    void restingLimitPartialFillDoesNotFlagRemainderCancelled() {
        limit(OrderSide.SELL, "100", "4");
        MatchResult r = limit(OrderSide.BUY, "100", "10");

        assertThat(r.isRemainderCancelled()).isFalse();
    }

    // ---------- market ----------

    @Test
    void marketOrderSweepsLevelsAndNeverRests() {
        limit(OrderSide.SELL, "100", "3");
        limit(OrderSide.SELL, "102", "3");

        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.MARKET, TimeInForce.DAY, null, "10"));

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.PARTIAL_FILL);
        assertThat(r.getTrades()).hasSize(2);
        assertThat(book().getBestBid()).as("market remainder must not rest").isNull();
        assertThat(book().getOrderCount()).isZero();
    }

    @Test
    void marketOrderWithNoLiquidityIsRejected() {
        MatchResult r = engine.process(order(OrderSide.SELL, OrderType.MARKET, TimeInForce.DAY, null, "1"));
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
    }

    // ---------- IOC ----------

    @Test
    void iocOrderTypeCancelsRemainder() {
        limit(OrderSide.SELL, "100", "4");
        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.IOC, TimeInForce.IOC, "100", "10"));

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.PARTIAL_FILL);
        assertThat(book().getBestBid()).isNull();
    }

    @Test
    void limitWithIocTimeInForceDoesNotRest() {
        // this is how the FIX gateway delivers IOC: OrdType=LIMIT, TimeInForce=IOC
        limit(OrderSide.SELL, "100", "4");
        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.IOC, "100", "10"));

        assertThat(r.getTrades()).hasSize(1);
        assertThat(book().getBestBid()).as("IOC remainder must be cancelled, not rested").isNull();
    }

    // ---------- FOK ----------

    @Test
    void fokRejectsWhenNotEnoughLiquidityAndLeavesBookUntouched() {
        limit(OrderSide.SELL, "100", "5");
        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.FOK, TimeInForce.FOK, "100", "10"));

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(book().getBestAsk().getTotalQuantity()).isEqualByComparingTo("5");
    }

    @Test
    void fokRespectsLimitPrice() {
        limit(OrderSide.SELL, "100", "5");
        limit(OrderSide.SELL, "110", "5");

        // enough total size, but only 5 is at or below the 105 limit
        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.FOK, TimeInForce.FOK, "105", "10"));

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(r.getTrades()).isEmpty();
        assertThat(book().getOrderCount()).isEqualTo(2);
    }

    @Test
    void fokFillsCompletelyWhenPossible() {
        limit(OrderSide.SELL, "100", "5");
        limit(OrderSide.SELL, "101", "5");

        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.FOK, TimeInForce.FOK, "101", "10"));

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(book().getOrderCount()).isZero();
    }

    @Test
    void limitWithFokTimeInForceIsAllOrNothing() {
        // FIX delivery of FOK: OrdType=LIMIT, TimeInForce=FOK
        limit(OrderSide.SELL, "100", "5");
        MatchResult r = engine.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.FOK, "100", "10"));

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(book().getBestBid()).isNull();
        assertThat(book().getBestAsk().getTotalQuantity()).isEqualByComparingTo("5");
    }

    // ---------- regression: fill state used for execution reports ----------

    @Test
    void incomingOrderRemainingQtyIsSyncedAfterFullFill() {
        limit(OrderSide.SELL, "100", "10");
        Order buy = order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "100", "10");

        engine.process(buy);

        // the publisher reads this to decide FILLED vs PARTIALLY_FILLED
        assertThat(buy.getRemainingQty()).isEqualByComparingTo("0");
    }

    @Test
    void tradesCarryTakerAndMakerFillState() {
        limit(OrderSide.SELL, "100", "4");    // O1
        limit(OrderSide.SELL, "102", "10");   // O2

        MatchResult r = limit(OrderSide.BUY, "102", "6");   // O3: 4@100 + 2@102

        Trade first = r.getTrades().get(0);
        assertThat(first.getMaker().orderId()).isEqualTo("O1");
        assertThat(first.getMaker().isFullyFilled()).isTrue();
        assertThat(first.getMaker().side()).isEqualTo(OrderSide.SELL);
        assertThat(first.getTaker().leavesQty()).isEqualByComparingTo("2");

        Trade second = r.getTrades().get(1);
        assertThat(second.getMaker().orderId()).isEqualTo("O2");
        assertThat(second.getMaker().cumQty()).isEqualByComparingTo("2");
        assertThat(second.getMaker().leavesQty()).isEqualByComparingTo("8");
        assertThat(second.getMaker().isFullyFilled()).isFalse();

        // taker VWAP = (4*100 + 2*102) / 6 = 100.666...
        assertThat(second.getTaker().isFullyFilled()).isTrue();
        assertThat(second.getTaker().cumQty()).isEqualByComparingTo("6");
        assertThat(second.getTaker().avgPx()).isEqualByComparingTo("100.66666667");
    }

    @Test
    void makerCumulativeStateSpansMultipleIncomingOrders() {
        limit(OrderSide.SELL, "100", "10");   // O1 rests
        limit(OrderSide.BUY, "100", "3");     // first hit
        MatchResult r = limit(OrderSide.BUY, "100", "7");   // second hit completes O1

        Trade.FillState maker = r.getTrades().get(0).getMaker();
        assertThat(maker.cumQty()).isEqualByComparingTo("10");
        assertThat(maker.isFullyFilled()).isTrue();
        assertThat(maker.avgPx()).isEqualByComparingTo("100");
    }

    // ---------- multi-instrument isolation ----------

    @Test
    void booksAreIsolatedPerInstrument() {
        limit(OrderSide.SELL, "100", "5");
        Order other = order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "200", "5");
        other.setInstrumentId("MSFT");

        MatchResult r = engine.process(other);

        assertThat(r.hasTraded()).isFalse();
        assertThat(engine.getBook("MSFT").getBestBidPrice()).isEqualByComparingTo("200");
        assertThat(book().getBestAskPrice()).isEqualByComparingTo("100");
    }
}
