package tradeexchange.exchangeservice.pipeline;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import quickfix.SessionID;
import tradeexchange.exchangeservice.domain.Enum.EventType;
import tradeexchange.exchangeservice.domain.Enum.OrderSide;
import tradeexchange.exchangeservice.domain.Enum.OrderType;
import tradeexchange.exchangeservice.domain.Enum.TimeInForce;
import tradeexchange.exchangeservice.domain.SequenceNumberGenerator;
import tradeexchange.exchangeservice.fix.publisher.MarketDepthPublisher;
import tradeexchange.exchangeservice.fix.publisher.OrderStatusPublisher;
import tradeexchange.exchangeservice.kafka.TradePublisher;
import tradeexchange.exchangeservice.matching.MatchResult;
import tradeexchange.exchangeservice.matching.MatchingEngine;
import tradeexchange.exchangeservice.orderbook.OrderBookManager;
import tradeexchange.exchangeservice.persistence.OrderAuditHandler;
import tradeexchange.exchangeservice.persistence.TradePersistenceHandler;

import java.math.BigDecimal;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Several brokers on one exchange: each side of a trade is reported to its own session. */
class OrderEventHandlerTest {

    private static final SessionID USERS = new SessionID("FIX.4.4", "LSE", "JPMC");
    private static final SessionID SIM = new SessionID("FIX.4.4", "LSE", "SIMBROKER");

    private OrderStatusPublisher statusPublisher;
    private MarketDepthPublisher depthPublisher;
    private OrderEventHandler handler;

    @BeforeEach
    void setUp() {
        statusPublisher = mock(OrderStatusPublisher.class);
        depthPublisher = mock(MarketDepthPublisher.class);
        handler = new OrderEventHandler(
                new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator()),
                statusPublisher, mock(TradePublisher.class), depthPublisher,
                mock(TradePersistenceHandler.class), mock(OrderAuditHandler.class));
    }

    private void newOrder(String id, SessionID session, OrderSide side, String price, String qty) {
        OrderEvent e = new OrderEvent();
        e.eventType = EventType.NEW_ORDER;
        e.orderId = id;
        e.clientId = id + "-client";
        e.instrumentId = "AAPL";
        e.side = side;
        e.type = OrderType.LIMIT;
        e.timeInForce = TimeInForce.GTC;
        e.price = new BigDecimal(price);
        e.quantity = new BigDecimal(qty);
        e.sessionId = session;
        handler.onEvent(e, 0, true);
    }

    private void newStop(String id, SessionID session, OrderSide side, String stop, String qty) {
        OrderEvent e = new OrderEvent();
        e.eventType = EventType.NEW_ORDER;
        e.orderId = id;
        e.clientId = id + "-client";
        e.instrumentId = "AAPL";
        e.side = side;
        e.type = OrderType.STOP;
        e.timeInForce = TimeInForce.GTC;
        e.stopPrice = new BigDecimal(stop);
        e.quantity = new BigDecimal(qty);
        e.sessionId = session;
        handler.onEvent(e, 0, true);
    }

    @Test
    void firedStopIsReportedToItsOwnerEvenWhenOthersTradesSetItOff() {
        newOrder("sim-bid", SIM, OrderSide.BUY, "99", "10");     // liquidity for the stop
        newStop("user-stop", USERS, OrderSide.SELL, "100", "5");
        assertThat(handler.trackedOrderCount()).isEqualTo(2);       // a waiting stop is still tracked

        newOrder("sim-ask", SIM, OrderSide.SELL, "100", "1");
        newOrder("sim-buy", SIM, OrderSide.BUY, "100", "1");      // trade at 100 fires the stop

        verify(statusPublisher).publish(argThat(r -> r.getOrder().getOrderId().equals("user-stop")
                && r.getOrder().getType() == OrderType.MARKET && r.isFullyFilled()), eq(USERS), any());
    }

    private void cancel(String id, SessionID session) {
        OrderEvent e = new OrderEvent();
        e.eventType = EventType.CANCEL_ORDER;
        e.orderId = id;
        e.instrumentId = "AAPL";
        e.cancelRequestId = id + "-c";
        e.sessionId = session;
        handler.onEvent(e, 0, true);
    }

    @SuppressWarnings("unchecked")
    @Test
    void makerFillIsRoutedToTheMakersOwnSession() {
        newOrder("sim-ask", SIM, OrderSide.SELL, "100", "10");     // simulator rests an offer
        newOrder("user-buy", USERS, OrderSide.BUY, "100", "4");    // a user lifts it

        ArgumentCaptor<MatchResult> result = ArgumentCaptor.forClass(MatchResult.class);
        ArgumentCaptor<Function<String, SessionID>> sessionOf = ArgumentCaptor.forClass(Function.class);
        verify(statusPublisher, times(2)).publish(result.capture(), any(), sessionOf.capture());

        // the taker's reports go to the user's session...
        verify(statusPublisher).publish(argThat(r -> r.getOrder().getOrderId().equals("user-buy")), eq(USERS), any());
        // ...and the maker is resolved to the simulator's session
        assertThat(sessionOf.getValue().apply("sim-ask")).isEqualTo(SIM);
    }

    @Test
    void filledAndCancelledOrdersAreForgotten() {
        newOrder("a", SIM, OrderSide.SELL, "100", "5");
        newOrder("b", USERS, OrderSide.BUY, "100", "5");   // fills both completely
        newOrder("c", SIM, OrderSide.SELL, "101", "5");    // rests
        assertThat(handler.trackedOrderCount()).isEqualTo(1);

        cancel("c", SIM);
        assertThat(handler.trackedOrderCount()).isZero();
    }

    @Test
    void disconnectingBrokerHasItsRestingOrdersCancelledOthersUntouched() {
        newOrder("sim-1", SIM, OrderSide.SELL, "101", "5");
        newOrder("sim-2", SIM, OrderSide.BUY, "99", "5");
        newOrder("user-1", USERS, OrderSide.BUY, "98", "5");

        OrderEvent logout = new OrderEvent();
        logout.eventType = EventType.SESSION_LOGOUT;
        logout.sessionId = SIM;
        handler.onEvent(logout, 0, true);

        assertThat(handler.trackedOrderCount()).isEqualTo(1);   // only the user's order is left
        // a later order from the user can no longer trade against the simulator's old quotes
        newOrder("user-2", USERS, OrderSide.BUY, "101", "5");
        verify(statusPublisher).publish(argThat(r -> r.getOrder().getOrderId().equals("user-2") && !r.hasTraded()),
                eq(USERS), any());
    }

    @Test
    void depthIsPublishedWhenTheBookChangesButNotForAnUnknownCancel() {
        newOrder("a", SIM, OrderSide.SELL, "100", "5");    // rests -> depth
        cancel("nope", USERS);                              // unknown -> cancel reject, no depth
        cancel("a", SIM);                                   // removed -> depth

        verify(depthPublisher, times(2)).publish(any(), any());
        verify(statusPublisher).publishCancelReject(eq("nope"), any(), any(), eq(USERS));
    }

    @Test
    void timerEndsTheOpeningAuctionAndReportsBothSidesToTheirOwnSessions() {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong(1_000);
        handler = new OrderEventHandler(
                new MatchingEngine(new OrderBookManager(), new SequenceNumberGenerator(),
                        tradeexchange.exchangeservice.rules.MarketRules.DEFAULT,
                        tradeexchange.exchangeservice.rules.SessionRules.DEFAULT, clock::get),
                statusPublisher, mock(TradePublisher.class), depthPublisher,
                mock(TradePersistenceHandler.class), mock(OrderAuditHandler.class));

        newOrder("sim-ask", SIM, OrderSide.SELL, "100", "5");
        newOrder("user-bid", USERS, OrderSide.BUY, "101", "5");   // crosses, but the auction is on
        assertThat(handler.trackedOrderCount()).isEqualTo(2);

        OrderEvent timer = new OrderEvent();
        timer.eventType = EventType.TIMER;
        handler.onEvent(timer, 0, true);
        verify(statusPublisher, never()).publishAuctionFills(any(), any());   // not over yet

        clock.addAndGet(30_000);
        timer.eventType = EventType.TIMER;   // the handler clears each event after use
        handler.onEvent(timer, 0, true);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Function<String, SessionID>> sessionOf = ArgumentCaptor.forClass(Function.class);
        ArgumentCaptor<tradeexchange.exchangeservice.matching.AuctionResult> auction =
                ArgumentCaptor.forClass(tradeexchange.exchangeservice.matching.AuctionResult.class);
        verify(statusPublisher).publishAuctionFills(auction.capture(), sessionOf.capture());
        assertThat(auction.getValue().volume()).isEqualByComparingTo("5");
        assertThat(handler.trackedOrderCount()).isZero();   // both fully filled, forgotten
        // depth with the new phase is published after the uncross
        verify(depthPublisher, atLeast(3)).publish(any(), any());
    }
}
