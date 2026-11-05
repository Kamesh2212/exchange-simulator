package banking.orderservice.service;

import banking.orderservice.client.PortfolioClient;
import banking.orderservice.dto.external.CashRequest;
import banking.orderservice.dto.external.FillRequest;
import banking.orderservice.dto.external.SharesRequest;
import banking.orderservice.entity.Order;
import banking.orderservice.entity.OrderExecution;
import banking.orderservice.entity.enums.OrderSide;
import banking.orderservice.entity.enums.OrderStatus;
import banking.orderservice.entity.enums.OrderType;
import banking.orderservice.repository.OrderExecutionRepository;
import banking.orderservice.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** How execution reports move an order through its lifecycle and settle the portfolio — reliably. */
class OrderSettlementServiceTest {

    private static final UUID USER = UUID.randomUUID();

    private OrderRepository orders;
    private OrderExecutionRepository executions;
    private PortfolioClient portfolio;
    private OrderSettlementService settlement;

    private Order order;
    private final Map<String, OrderExecution> execStore = new LinkedHashMap<>();
    private final List<Order> allOrders = new ArrayList<>();

    @BeforeEach
    void setUp() {
        orders = mock(OrderRepository.class);
        executions = mock(OrderExecutionRepository.class);
        portfolio = mock(PortfolioClient.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        settlement = new OrderSettlementService(orders, executions, portfolio, txManager);

        // in-memory fakes
        when(orders.save(any())).thenAnswer(i -> i.getArgument(0));
        when(orders.findByIdForUpdate(any())).thenAnswer(i -> find(i.getArgument(0)));
        when(orders.findById(any())).thenAnswer(i -> find(i.getArgument(0)));
        when(orders.findByStatusInAndCreatedAtBefore(any(), any())).thenAnswer(i -> {
            Collection<OrderStatus> st = i.getArgument(0);
            LocalDateTime before = i.getArgument(1);
            return allOrders.stream().filter(o -> st.contains(o.getStatus()) && o.getCreatedAt().isBefore(before)).toList();
        });
        when(orders.findTop100ByReservationReleasedTrueAndReservationReturnedFalse()).thenAnswer(i ->
                allOrders.stream().filter(o -> o.isReservationReleased() && !o.isReservationReturned()).toList());

        when(executions.existsByExecId(anyString())).thenAnswer(i -> execStore.containsKey(i.<String>getArgument(0)));
        when(executions.save(any())).thenAnswer(i -> {
            OrderExecution e = i.getArgument(0);
            execStore.put(e.getExecId(), e);
            return e;
        });
        when(executions.markSettled(anyString())).thenAnswer(i -> {
            execStore.get(i.<String>getArgument(0)).setSettled(true);
            return 1;
        });
        when(executions.findTop100BySettledFalseOrderByExecutedAtAsc()).thenAnswer(i ->
                execStore.values().stream().filter(e -> !e.isSettled()).toList());
        when(executions.findByOrderIdOrderByExecutedAtAsc(any())).thenAnswer(i ->
                execStore.values().stream().filter(e -> e.getOrderId().equals(i.getArgument(0))).toList());
    }

    private Optional<Order> find(UUID id) {
        return allOrders.stream().filter(o -> o.getId().equals(id)).findFirst();
    }

    private Order given(OrderSide side, String qty, String limit, String reserved) {
        order = Order.builder()
                .id(UUID.randomUUID()).userId(USER).portfolioId(UUID.randomUUID())
                .instrumentId(UUID.randomUUID()).symbol("AAPL")
                .side(side).orderType(OrderType.LIMIT)
                .quantity(new BigDecimal(qty)).price(new BigDecimal(limit))
                .reservedCash(reserved == null ? null : new BigDecimal(reserved))
                .status(OrderStatus.EXECUTING)
                .createdAt(LocalDateTime.now().minusMinutes(1))
                .build();
        allOrders.add(order);
        return order;
    }

    private void fill(String execId, String qty, String px) {
        settlement.onFill(order.getId(), execId, new BigDecimal(qty), new BigDecimal(px));
    }

    // ---------------------------------------------------------------- fills

    @Test
    void partialBuyFillSettlesImmediatelyWithProRataReleaseAndExecIdAsKey() {
        given(OrderSide.BUY, "10", "100", "1000");

        fill("E1", "4", "99");

        ArgumentCaptor<FillRequest> sent = ArgumentCaptor.forClass(FillRequest.class);
        verify(portfolio).applyFill(eq(USER), eq("E1"), sent.capture());
        assertThat(sent.getValue().getQuantity()).isEqualByComparingTo("4");
        assertThat(sent.getValue().getReleaseReservedCash()).isEqualByComparingTo("400");
        assertThat(execStore.get("E1").isSettled()).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        verify(portfolio, never()).releaseCash(any(), any(), any());
    }

    @Test
    void duplicateExecutionReportIsIgnored() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "4", "99");
        fill("E1", "4", "99");

        verify(portfolio, times(1)).applyFill(any(), any(), any());
        assertThat(order.getFilledQuantity()).isEqualByComparingTo("4");
    }

    @Test
    void completingFillsGiveVwapAndFilledStatus() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "4", "99");
        fill("E2", "6", "100");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(order.getExecutedPrice()).isEqualByComparingTo("99.6");
        assertThat(order.isReservationReturned()).isTrue();   // nothing left over, confirmed
        verify(portfolio, never()).releaseCash(any(), any(), any());
    }

    @Test
    void pendingCancelSurvivesAPartialFill() {
        given(OrderSide.BUY, "10", "100", "1000");
        order.setStatus(OrderStatus.PENDING_CANCEL);
        fill("E1", "3", "100");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_CANCEL);
    }

    // ---------------------------------------------------------------- fees

    @Test
    void feeIsRecordedPerFillTotalledOnTheOrderAndSentToPortfolio() {
        given(OrderSide.BUY, "10", "100", "1001");   // 1000 + worst-case 0.10% taker fee
        settlement.onFill(order.getId(), "E1", new BigDecimal("4"), new BigDecimal("100"), new BigDecimal("0.40"));
        settlement.onFill(order.getId(), "E2", new BigDecimal("6"), new BigDecimal("100"), new BigDecimal("0.12"));

        assertThat(execStore.get("E1").getFee()).isEqualByComparingTo("0.40");
        assertThat(execStore.get("E2").getFee()).isEqualByComparingTo("0.12");
        assertThat(order.getFeesPaid()).isEqualByComparingTo("0.52");

        ArgumentCaptor<FillRequest> sent = ArgumentCaptor.forClass(FillRequest.class);
        verify(portfolio, times(2)).applyFill(eq(USER), anyString(), sent.capture());
        assertThat(sent.getAllValues()).extracting(FillRequest::getFee)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.40"), new BigDecimal("0.12"));
        // the whole reservation, fee buffer included, is consumed by the two fills
        assertThat(sent.getAllValues().get(0).getReleaseReservedCash()).isEqualByComparingTo("400.4");
        assertThat(sent.getAllValues().get(1).getReleaseReservedCash()).isEqualByComparingTo("600.6");
    }

    @Test
    void retriedFillResendsTheSameFee() {
        given(OrderSide.SELL, "5", "100", null);
        doThrow(new RuntimeException("down")).doReturn(null)
                .when(portfolio).applyFill(any(), anyString(), any());

        settlement.onFill(order.getId(), "E1", new BigDecimal("5"), new BigDecimal("100"), new BigDecimal("0.1"));
        settlement.retryPending();

        ArgumentCaptor<FillRequest> sent = ArgumentCaptor.forClass(FillRequest.class);
        verify(portfolio, times(2)).applyFill(eq(USER), eq("E1"), sent.capture());
        assertThat(sent.getAllValues()).allSatisfy(f -> assertThat(f.getFee()).isEqualByComparingTo("0.1"));
        assertThat(execStore.get("E1").isSettled()).isTrue();
    }

    @Test
    void fillWithoutAFeeChargesNothing() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "10", "100");
        assertThat(order.getFeesPaid()).isZero();
        ArgumentCaptor<FillRequest> sent = ArgumentCaptor.forClass(FillRequest.class);
        verify(portfolio).applyFill(eq(USER), eq("E1"), sent.capture());
        assertThat(sent.getValue().getFee()).isZero();
    }

    // ---------------------------------------------------------------- reliability: portfolio down

    @Test
    void fillIsRecordedEvenIfThePortfolioIsDownAndSettledOnRetry() {
        given(OrderSide.BUY, "10", "100", "1000");
        doThrow(new RuntimeException("portfolio down")).when(portfolio).applyFill(any(), any(), any());

        fill("E1", "4", "100");

        assertThat(order.getFilledQuantity()).isEqualByComparingTo("4");      // the trade happened
        assertThat(execStore.get("E1").isSettled()).isFalse();               // money not moved yet

        reset(portfolio);                                                    // portfolio is back
        settlement.retryPending();

        verify(portfolio).applyFill(eq(USER), eq("E1"), any());              // same key: can't double-apply
        assertThat(execStore.get("E1").isSettled()).isTrue();
        settlement.retryPending();
        verify(portfolio, times(1)).applyFill(any(), any(), any());          // nothing left to retry
    }

    @Test
    void leftoverReleaseDoesNotWaitForAnUnsettledFillAndTotalsStillAddUp() {
        given(OrderSide.BUY, "10", "100", "1000");
        doThrow(new RuntimeException("down")).when(portfolio).applyFill(any(), any(), any());
        fill("E1", "4", "100");                                   // pending: will release its own 400
        settlement.onCancelled(order.getId(), null);

        // the leftover excludes the pending fill's share, so releasing it now is exact
        verify(portfolio).releaseCash(eq(USER), eq("release:" + order.getId()),
                argThat(r -> r.getAmount().compareTo(new BigDecimal("600")) == 0));

        reset(portfolio);
        settlement.retryPending();
        ArgumentCaptor<FillRequest> retried = ArgumentCaptor.forClass(FillRequest.class);
        verify(portfolio).applyFill(eq(USER), eq("E1"), retried.capture());
        assertThat(retried.getValue().getReleaseReservedCash()).isEqualByComparingTo("400");   // 600 + 400 = 1000
        verify(portfolio, never()).releaseCash(any(), any(), any());                           // not released twice
    }

    @Test
    void failedReleaseIsRetriedWithTheSameKey() {
        given(OrderSide.BUY, "10", "100", "1000");
        doThrow(new RuntimeException("timeout")).when(portfolio).releaseCash(any(), any(), any());
        settlement.onRejected(order.getId(), "No liquidity");
        assertThat(order.isReservationReturned()).isFalse();

        reset(portfolio);
        settlement.retryPending();

        verify(portfolio).releaseCash(eq(USER), eq("release:" + order.getId()), any());
        assertThat(order.isReservationReturned()).isTrue();
    }

    // ---------------------------------------------------------------- cancels / rejects

    @Test
    void cancelAfterPartialFillReleasesOnlyTheUnusedCash() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "4", "100");
        settlement.onCancelled(order.getId(), null);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        ArgumentCaptor<CashRequest> released = ArgumentCaptor.forClass(CashRequest.class);
        verify(portfolio).releaseCash(eq(USER), anyString(), released.capture());
        assertThat(released.getValue().getAmount()).isEqualByComparingTo("600");
    }

    @Test
    void cancelledSellReleasesUnfilledShares() {
        given(OrderSide.SELL, "10", "100", null);
        fill("E1", "7", "100");
        settlement.onCancelled(order.getId(), "IOC remainder");

        ArgumentCaptor<SharesRequest> released = ArgumentCaptor.forClass(SharesRequest.class);
        verify(portfolio).releaseShares(eq(USER), anyString(), released.capture());
        assertThat(released.getValue().getQuantity()).isEqualByComparingTo("3");
    }

    @Test
    void lateCancelOnFilledOrderChangesNothing() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "10", "100");
        reset(portfolio);
        settlement.onCancelled(order.getId(), null);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.FILLED);
        verifyNoInteractions(portfolio);
    }

    @Test
    void leftoverIsReleasedOnlyOnceEvenIfTerminalEventsRepeat() {
        given(OrderSide.BUY, "10", "100", "1000");
        settlement.onCancelled(order.getId(), null);
        settlement.onCancelled(order.getId(), null);
        settlement.onRejected(order.getId(), "late");
        settlement.retryPending();
        verify(portfolio, times(1)).releaseCash(any(), any(), any());
    }

    @Test
    void cancelRejectRestoresWorkingStatus() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "2", "100");
        order.setStatus(OrderStatus.PENDING_CANCEL);
        settlement.onCancelRejected(order.getId(), "too late");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
    }

    // ---------------------------------------------------------------- reconnect (the stuck-order bug)

    @Test
    void reconnectCancelsOrdersFromBeforeTheSessionAndReturnsTheirReservations() {
        Order resting = given(OrderSide.BUY, "10", "50", "500");
        Order partial = given(OrderSide.SELL, "10", "200", null);
        fill("E1", "4", "200");                                              // partial now 4/10
        Order done = given(OrderSide.BUY, "1", "100", "100");
        done.setStatus(OrderStatus.FILLED);

        LocalDateTime connectedAt = LocalDateTime.now();
        Order afterReconnect = given(OrderSide.BUY, "1", "50", "50");
        afterReconnect.setCreatedAt(connectedAt.plusSeconds(1));

        List<Order> cancelled = settlement.cancelOrdersFromBefore(connectedAt);

        assertThat(cancelled).containsExactlyInAnyOrder(resting, partial);
        assertThat(resting.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(resting.getFailureReason()).contains("connection to the exchange was reset");
        assertThat(partial.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(done.getStatus()).isEqualTo(OrderStatus.FILLED);          // finished orders untouched
        assertThat(afterReconnect.getStatus()).isEqualTo(OrderStatus.EXECUTING); // placed after: kept

        verify(portfolio).releaseCash(eq(USER), eq("release:" + resting.getId()),
                argThat(r -> r.getAmount().compareTo(new BigDecimal("500")) == 0));
        verify(portfolio).releaseShares(eq(USER), eq("release:" + partial.getId()),
                argThat(r -> r.getQuantity().compareTo(new BigDecimal("6")) == 0));
    }

    @Test
    void aLateFillForAnOrderCancelledByReconnectIsStillSettled() {
        given(OrderSide.BUY, "10", "50", "500");
        settlement.cancelOrdersFromBefore(LocalDateTime.now());
        fill("E9", "2", "50");                                               // the trade really happened
        verify(portfolio).applyFill(eq(USER), eq("E9"), any());
        assertThat(order.getFilledQuantity()).isEqualByComparingTo("2");
    }
}
