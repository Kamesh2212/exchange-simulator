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
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.rules.MarketRules;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Fees, tick/lot sizes, price bands and MARKET order protection, through the engine. */
class MarketRulesTest {

    private static final String SYM = "AAPL";

    private MatchingEngine engine;
    private int nextId;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(), MarketRules.DEFAULT);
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

    /** Puts a trade at {@code price} on the tape so price bands have a reference. */
    private void tradeAt(String price) {
        limit(OrderSide.SELL, price, "1");
        limit(OrderSide.BUY, price, "1");
        assertThat(engine.getBook(SYM).getLastTradePrice()).isEqualByComparingTo(price);
    }

    // ---------- fees ----------

    @Test
    void makerAndTakerPayTheirOwnRates() {
        limit(OrderSide.SELL, "100.00", "50");
        MatchResult r = limit(OrderSide.BUY, "100.00", "50");

        Trade t = r.getTrades().get(0);
        // value 5,000: taker 0.10% = 5.00, maker 0.02% = 1.00
        assertThat(t.getTaker().fee()).isEqualByComparingTo("5.0000");
        assertThat(t.getMaker().fee()).isEqualByComparingTo("1.0000");
    }

    @Test
    void feeIsChargedPerFillAtTheFillPrice() {
        limit(OrderSide.SELL, "100.00", "10");
        limit(OrderSide.SELL, "101.00", "10");
        MatchResult r = limit(OrderSide.BUY, "101.00", "20");

        assertThat(r.getTrades()).hasSize(2);
        assertThat(r.getTrades().get(0).getTaker().fee()).isEqualByComparingTo("1.0000");   // 1000 * 0.001
        assertThat(r.getTrades().get(1).getTaker().fee()).isEqualByComparingTo("1.0100");   // 1010 * 0.001
    }

    @Test
    void feesRoundHalfUpToFourDecimals() {
        MarketRules rules = MarketRules.DEFAULT;
        // 3 * 33.33 = 99.99; * 0.0002 = 0.019998 -> 0.0200
        assertThat(rules.fee(bd("3"), bd("33.33"), true)).isEqualByComparingTo("0.0200");
        // 7 * 0.01 * 0.001 = 0.00007 -> 0.0001
        assertThat(rules.fee(bd("7"), bd("0.01"), false)).isEqualByComparingTo("0.0001");
    }

    @Test
    void engineWithoutRulesChargesNoFees() {
        MatchingEngine plain = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator());
        Order sell = order(OrderSide.SELL, OrderType.LIMIT, TimeInForce.GTC, "100.123", "10");
        Order buy = order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "100.123", "10");
        plain.process(sell);
        Trade t = plain.process(buy).getTrades().get(0);
        assertThat(t.getTaker().fee()).isZero();
        assertThat(t.getMaker().fee()).isZero();
    }

    // ---------- tick and lot size ----------

    @Test
    void priceOffTheTickGridIsRejected() {
        MatchResult r = limit(OrderSide.BUY, "100.005", "10");
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(r.getRejectReason()).contains("tick size 0.01");
        assertThat(engine.getBook(SYM).getOrderCount()).isZero();
    }

    @Test
    void priceOnTheTickGridIsAccepted() {
        assertThat(limit(OrderSide.BUY, "100.10", "10").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(limit(OrderSide.BUY, "100", "10").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
    }

    @Test
    void fractionalQuantityIsRejectedWithWholeShareLots() {
        MatchResult r = limit(OrderSide.BUY, "100", "1.5");
        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(r.getRejectReason()).contains("lot size 1");
    }

    @Test
    void largerLotSizeIsEnforced() {
        MarketRules lots = new MarketRules(bd("0.01"), bd("100"), null, null, null, null);
        MatchingEngine e = new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(), lots);
        assertThat(e.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "10", "150"))
                .getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(e.process(order(OrderSide.BUY, OrderType.LIMIT, TimeInForce.GTC, "10", "300"))
                .getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
    }

    @Test
    void zeroQuantityIsRejected() {
        assertThat(limit(OrderSide.BUY, "100", "0").getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
    }

    // ---------- price bands ----------

    @Test
    void noBandBeforeTheFirstTrade() {
        // nothing has traded: there is no reference, so any sensible price is allowed
        assertThat(limit(OrderSide.BUY, "500", "1").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
    }

    @Test
    void limitFurtherThanTenPercentFromLastTradeIsRejected() {
        tradeAt("100");
        MatchResult high = limit(OrderSide.BUY, "110.01", "1");
        MatchResult low = limit(OrderSide.SELL, "89.99", "1");

        assertThat(high.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(high.getRejectReason()).contains("more than 10%").contains("last trade 100")
                .contains("allowed 90 to 110");
        assertThat(low.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
    }

    @Test
    void limitAtTheBandEdgeIsAccepted() {
        tradeAt("100");
        assertThat(limit(OrderSide.BUY, "90.00", "1").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(limit(OrderSide.SELL, "110.00", "1").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
    }

    @Test
    void bandFollowsTheLastTrade() {
        tradeAt("100");
        tradeAt("109");
        // 119 is within 10% of 109 (98.10 .. 119.90) though not of 100
        assertThat(limit(OrderSide.SELL, "119.00", "1").getFinalStatus()).isEqualTo(OrderStatus.ACCEPTED);
    }

    // ---------- MARKET order protection ----------

    @Test
    void marketBuyStopsAtFivePercentAboveLastTrade() {
        tradeAt("100");
        limit(OrderSide.SELL, "102", "10");
        limit(OrderSide.SELL, "105", "10");
        limit(OrderSide.SELL, "105.01", "10");   // beyond 105.00 — must not fill

        MatchResult r = market(OrderSide.BUY, "30");

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.PARTIAL_FILL);
        assertThat(r.isRemainderCancelled()).isTrue();
        assertThat(r.getTrades()).extracting(Trade::getExecutionPrice)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(bd("102"), bd("105"));
        assertThat(engine.getBook(SYM).getBestAskPrice()).isEqualByComparingTo("105.01");
    }

    @Test
    void marketSellStopsAtFivePercentBelowLastTrade() {
        tradeAt("100");
        limit(OrderSide.BUY, "96", "10");
        limit(OrderSide.BUY, "94.99", "10");

        MatchResult r = market(OrderSide.SELL, "20");

        assertThat(r.getTrades()).hasSize(1);
        assertThat(r.getTrades().get(0).getExecutionPrice()).isEqualByComparingTo("96");
        assertThat(r.isRemainderCancelled()).isTrue();
    }

    @Test
    void marketOrderWithAllLiquidityBeyondTheLimitIsRejectedWithAClearReason() {
        tradeAt("100");
        limit(OrderSide.SELL, "106", "10");

        MatchResult r = market(OrderSide.BUY, "5");

        assertThat(r.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(r.getRejectReason()).contains("MARKET protection limit 105").contains("best ask 106");
        assertThat(engine.getBook(SYM).getBestAskPrice()).isEqualByComparingTo("106");
    }

    @Test
    void beforeAnyTradeProtectionIsMeasuredFromTheBestOppositePrice() {
        limit(OrderSide.SELL, "200", "5");
        limit(OrderSide.SELL, "210", "5");    // 200 * 1.05 = 210 — exactly at the limit
        limit(OrderSide.SELL, "210.01", "5");

        MatchResult r = market(OrderSide.BUY, "15");

        assertThat(r.getTrades()).hasSize(2);
        assertThat(r.isRemainderCancelled()).isTrue();
    }

    @Test
    void marketFokIsCheckedAgainstTheProtectionLimit() {
        tradeAt("100");
        limit(OrderSide.SELL, "104", "5");
        limit(OrderSide.SELL, "106", "5");

        MatchResult fok = engine.process(order(OrderSide.BUY, OrderType.MARKET, TimeInForce.FOK, null, "10"));

        assertThat(fok.getFinalStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(engine.getBook(SYM).getOrderCount()).isEqualTo(2);   // book untouched
    }

    @Test
    void marketBuyCostNeverExceedsFivePercentAboveReference() {
        // the guarantee order-service relies on when reserving cash for a MARKET buy
        tradeAt("100");
        for (int i = 0; i < 20; i++) limit(OrderSide.SELL, String.valueOf(100 + i), "10");

        MatchResult r = market(OrderSide.BUY, "500");

        assertThat(r.getTrades()).allSatisfy(t ->
                assertThat(t.getExecutionPrice()).isLessThanOrEqualTo(bd("105")));
    }

    // ---------- construction ----------

    @Test
    void invalidRulesAreRefused() {
        assertThatThrownBy(() -> new MarketRules(bd("0"), null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MarketRules(null, null, null, null, bd("-0.1"), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
