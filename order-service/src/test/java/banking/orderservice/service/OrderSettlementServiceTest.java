package banking.orderservice.service;

import banking.orderservice.client.PortfolioClient;
import banking.orderservice.dto.external.CashRequest;
import banking.orderservice.dto.external.FillRequest;
import banking.orderservice.dto.external.SharesRequest;
import banking.orderservice.entity.Order;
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
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** How execution reports move an order through its lifecycle and settle the portfolio. */
class OrderSettlementServiceTest {

    private static final UUID USER = UUID.randomUUID();

    private OrderRepository orders;
    private OrderExecutionRepository executions;
    private PortfolioClient portfolio;
    private OrderSettlementService settlement;

    private Order order;
    private final Set<String> seenExecIds = new HashSet<>();

    @BeforeEach
    void setUp() {
        orders = mock(OrderRepository.class);
        executions = mock(OrderExecutionRepository.class);
        portfolio = mock(PortfolioClient.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        settlement = new OrderSettlementService(orders, executions, portfolio, txManager);

        when(orders.save(any())).thenAnswer(i -> i.getArgument(0));
        when(executions.existsByExecId(anyString())).thenAnswer(i -> seenExecIds.contains(i.<String>getArgument(0)));
        when(executions.save(any())).thenAnswer(i -> {
            seenExecIds.add(((banking.orderservice.entity.OrderExecution) i.getArgument(0)).getExecId());
            return i.getArgument(0);
        });
    }

    private void given(OrderSide side, String qty, String limit, String reserved) {
        order = Order.builder()
                .id(UUID.randomUUID()).userId(USER).portfolioId(UUID.randomUUID())
                .instrumentId(UUID.randomUUID()).symbol("AAPL")
                .side(side).orderType(OrderType.LIMIT)
                .quantity(new BigDecimal(qty)).price(new BigDecimal(limit))
                .reservedCash(reserved == null ? null : new BigDecimal(reserved))
                .status(OrderStatus.EXECUTING)
                .build();
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));
        when(orders.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
    }

    private void fill(String execId, String qty, String px) {
        settlement.onFill(order.getId(), execId, new BigDecimal(qty), new BigDecimal(px));
    }

    // ---------- fills ----------

    @Test
    void partialBuyFillSettlesImmediatelyWithProRataRelease() {
        given(OrderSide.BUY, "10", "100", "1000");

        fill("E1", "4", "99");

        ArgumentCaptor<FillRequest> sent = ArgumentCaptor.forClass(FillRequest.class);
        verify(portfolio).applyFill(eq(USER), sent.capture());
        assertThat(sent.getValue().getQuantity()).isEqualByComparingTo("4");
        assertThat(sent.getValue().getPrice()).isEqualByComparingTo("99");
        assertThat(sent.getValue().getReleaseReservedCash()).isEqualByComparingTo("400");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        assertThat(order.getFilledQuantity()).isEqualByComparingTo("4");
        assertThat(order.getExecutedPrice()).isEqualByComparingTo("99");
        verify(portfolio, never()).releaseCash(any(), any());
    }

    @Test
    void duplicateExecutionReportIsIgnored() {
        given(OrderSide.BUY, "10", "100", "1000");

        fill("E1", "4", "99");
        fill("E1", "4", "99");   // same ExecID redelivered

        verify(portfolio, times(1)).applyFill(any(), any());
        assertThat(order.getFilledQuantity()).isEqualByComparingTo("4");
    }

    @Test
    void completingFillsGiveVwapAndFilledStatus() {
        given(OrderSide.BUY, "10", "100", "1000");

        fill("E1", "4", "99");
        fill("E2", "6", "100");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(order.getExecutedPrice()).isEqualByComparingTo("99.6");    // (396 + 600) / 10
        assertThat(order.getTotalValue()).isEqualByComparingTo("996");
        assertThat(order.getReservedCashReleased()).isEqualByComparingTo("1000");
        assertThat(order.isReservationReleased()).isTrue();
        verify(portfolio, never()).releaseCash(any(), any());   // nothing left over
    }

    @Test
    void pendingCancelSurvivesAPartialFill() {
        given(OrderSide.BUY, "10", "100", "1000");
        order.setStatus(OrderStatus.PENDING_CANCEL);

        fill("E1", "3", "100");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_CANCEL);
    }

    // ---------- cancels / rejects ----------

    @Test
    void cancelAfterPartialFillReleasesOnlyTheUnusedCash() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "4", "100");

        settlement.onCancelled(order.getId(), null);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        ArgumentCaptor<CashRequest> released = ArgumentCaptor.forClass(CashRequest.class);
        verify(portfolio).releaseCash(eq(USER), released.capture());
        assertThat(released.getValue().getAmount()).isEqualByComparingTo("600");
    }

    @Test
    void cancelledSellReleasesUnfilledShares() {
        given(OrderSide.SELL, "10", "100", null);
        fill("E1", "7", "100");

        settlement.onCancelled(order.getId(), "IOC remainder");

        ArgumentCaptor<SharesRequest> released = ArgumentCaptor.forClass(SharesRequest.class);
        verify(portfolio).releaseShares(eq(USER), released.capture());
        assertThat(released.getValue().getQuantity()).isEqualByComparingTo("3");
        assertThat(released.getValue().getSymbol()).isEqualTo("AAPL");
    }

    @Test
    void rejectReleasesEverythingAndRecordsReason() {
        given(OrderSide.BUY, "10", "100", "1000");

        settlement.onRejected(order.getId(), "No liquidity");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(order.getFailureReason()).isEqualTo("No liquidity");
        verify(portfolio).releaseCash(eq(USER), argThat(r -> r.getAmount().compareTo(new BigDecimal("1000")) == 0));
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

        verify(portfolio, times(1)).releaseCash(any(), any());
    }

    @Test
    void cancelRejectRestoresWorkingStatus() {
        given(OrderSide.BUY, "10", "100", "1000");
        fill("E1", "2", "100");
        order.setStatus(OrderStatus.PENDING_CANCEL);

        settlement.onCancelRejected(order.getId(), "too late");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
    }

    @Test
    void portfolioFailureMeansFillIsNotRecorded() {
        given(OrderSide.BUY, "10", "100", "1000");
        doThrow(new RuntimeException("portfolio down")).when(portfolio).applyFill(any(), any());

        try {
            fill("E1", "4", "100");
        } catch (RuntimeException expected) {
            // surfaced to the FIX handler, which logs it
        }

        assertThat(order.getFilledQuantity()).isEqualByComparingTo("0");
        assertThat(seenExecIds).isEmpty();
    }
}
