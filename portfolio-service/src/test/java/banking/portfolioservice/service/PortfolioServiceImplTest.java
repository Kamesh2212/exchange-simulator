package banking.portfolioservice.service;

import banking.portfolioservice.client.MarketDataClient;
import banking.portfolioservice.dto.request.CashRequest;
import banking.portfolioservice.dto.request.FillRequest;
import banking.portfolioservice.dto.request.SharesRequest;
import banking.portfolioservice.entity.Portfolio;
import banking.portfolioservice.entity.Position;
import banking.portfolioservice.exception.InsufficientFundsException;
import banking.portfolioservice.repository.PortfolioRepository;
import banking.portfolioservice.repository.PositionRepository;
import banking.portfolioservice.service.impl.PortfolioServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Reservation and settlement rules — repositories are in-memory fakes via Mockito. */
class PortfolioServiceImplTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID AAPL_ID = UUID.randomUUID();

    private PortfolioRepository portfolios;
    private PositionRepository positions;
    private PortfolioServiceImpl service;
    private final java.util.Set<String> appliedKeys = new java.util.HashSet<>();

    private Portfolio portfolio;
    private final List<Position> store = new ArrayList<>();

    @BeforeEach
    void setUp() {
        portfolios = mock(PortfolioRepository.class);
        positions = mock(PositionRepository.class);
        MarketDataClient market = mock(MarketDataClient.class);
        when(market.getPrice(anyString())).thenThrow(new RuntimeException("no market data in unit tests"));
        var processed = mock(banking.portfolioservice.repository.ProcessedOperationRepository.class);
        when(processed.existsById(anyString())).thenAnswer(i -> appliedKeys.contains(i.<String>getArgument(0)));
        when(processed.save(any())).thenAnswer(i -> {
            appliedKeys.add(((banking.portfolioservice.entity.ProcessedOperation) i.getArgument(0)).getIdempotencyKey());
            return i.getArgument(0);
        });
        service = new PortfolioServiceImpl(portfolios, positions, market, processed);

        portfolio = Portfolio.builder().id(UUID.randomUUID()).userId(USER)
                .cashBalance(new BigDecimal("1000")).build();
        when(portfolios.findByUserIdForUpdate(USER)).thenReturn(Optional.of(portfolio));
        when(portfolios.findByUserId(USER)).thenReturn(Optional.of(portfolio));
        when(portfolios.save(any())).thenAnswer(i -> i.getArgument(0));

        // tiny in-memory position table
        when(positions.findByPortfolioId(any())).thenAnswer(i -> List.copyOf(store));
        when(positions.findByPortfolioIdAndSymbol(any(), anyString())).thenAnswer(i ->
                store.stream().filter(p -> p.getSymbol().equals(i.getArgument(1))).findFirst());
        when(positions.save(any())).thenAnswer(i -> {
            Position p = i.getArgument(0);
            if (!store.contains(p)) store.add(p);
            return p;
        });
        doAnswer(i -> store.remove((Position) i.getArgument(0))).when(positions).delete(any());
    }

    private Position holding(String qty, String avgCost) {
        Position p = Position.builder().portfolio(portfolio).instrumentId(AAPL_ID).symbol("AAPL")
                .quantity(new BigDecimal(qty)).averageCost(new BigDecimal(avgCost)).build();
        store.add(p);
        return p;
    }

    private static FillRequest fill(FillRequest.Side side, String qty, String px, String release) {
        return fill(side, qty, px, release, null);
    }

    private static FillRequest fill(FillRequest.Side side, String qty, String px, String release, String fee) {
        return new FillRequest(side, AAPL_ID, "AAPL", new BigDecimal(qty), new BigDecimal(px),
                release == null ? null : new BigDecimal(release), fee == null ? null : new BigDecimal(fee));
    }

    // ---------- cash reservations ----------

    @Test
    void reserveCashReducesAvailableButNotBalance() {
        var r = service.reserveCash(USER, new CashRequest(new BigDecimal("600")), null);

        assertThat(r.getCashBalance()).isEqualByComparingTo("1000");
        assertThat(r.getReservedCash()).isEqualByComparingTo("600");
        assertThat(r.getAvailableCash()).isEqualByComparingTo("400");
    }

    @Test
    void cannotReserveMoreThanAvailable() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("600")), null);

        // the second order would double-spend: 600 + 600 > 1000
        assertThatThrownBy(() -> service.reserveCash(USER, new CashRequest(new BigDecimal("600")), null))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(portfolio.getReservedCash()).isEqualByComparingTo("600");
    }

    @Test
    void withdrawCannotTouchReservedCash() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("900")), null);

        assertThatThrownBy(() -> service.withdraw(USER, new CashRequest(new BigDecimal("200"))))
                .isInstanceOf(InsufficientFundsException.class);
    }

    @Test
    void releaseNeverDrivesReservationNegative() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("100")), null);
        service.releaseCash(USER, new CashRequest(new BigDecimal("100.004")), null);

        assertThat(portfolio.getReservedCash()).isEqualByComparingTo("0");
    }

    // ---------- share reservations ----------

    @Test
    void cannotSellSharesYouDoNotHave() {
        assertThatThrownBy(() -> service.reserveShares(USER, new SharesRequest("AAPL", BigDecimal.ONE), null))
                .isInstanceOf(InsufficientFundsException.class);
    }

    @Test
    void cannotReserveSameSharesTwice() {
        holding("10", "100");
        service.reserveShares(USER, new SharesRequest("AAPL", new BigDecimal("8")), null);

        assertThatThrownBy(() -> service.reserveShares(USER, new SharesRequest("AAPL", new BigDecimal("3")), null))
                .isInstanceOf(InsufficientFundsException.class);
    }

    // ---------- fills ----------

    @Test
    void buyFillPaysCashReleasesReservationAndAddsShares() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("500")), null);   // 5 @ limit 100

        // filled 5 @ 98 (price improvement): pays 490, releases the full 500 reserved
        var r = service.applyFill(USER, fill(FillRequest.Side.BUY, "5", "98", "500"), null);

        assertThat(r.getCashBalance()).isEqualByComparingTo("510");
        assertThat(r.getReservedCash()).isEqualByComparingTo("0");
        assertThat(r.getAvailableCash()).isEqualByComparingTo("510");
        assertThat(store).singleElement().satisfies(p -> {
            assertThat(p.getQuantity()).isEqualByComparingTo("5");
            assertThat(p.getAverageCost()).isEqualByComparingTo("98");
        });
    }

    @Test
    void buyFillsAverageTheCost() {
        holding("10", "100");
        service.applyFill(USER, fill(FillRequest.Side.BUY, "10", "110", "0"), null);

        assertThat(store.get(0).getQuantity()).isEqualByComparingTo("20");
        assertThat(store.get(0).getAverageCost()).isEqualByComparingTo("105");
    }

    @Test
    void sellingWholePositionBooksRealizedPnlAndRemovesPosition() {
        holding("10", "100");
        service.reserveShares(USER, new SharesRequest("AAPL", new BigDecimal("10")), null);

        // previously this path divided by zero when the position went flat
        var r = service.applyFill(USER, fill(FillRequest.Side.SELL, "10", "120", null), null);

        assertThat(r.getCashBalance()).isEqualByComparingTo("2200");
        assertThat(r.getRealizedPnl()).isEqualByComparingTo("200");
        assertThat(store).isEmpty();
    }

    @Test
    void partialSellKeepsAverageCostAndReleasesOnlyFilledShares() {
        holding("10", "100");
        service.reserveShares(USER, new SharesRequest("AAPL", new BigDecimal("6")), null);

        service.applyFill(USER, fill(FillRequest.Side.SELL, "4", "90", null), null);

        Position p = store.get(0);
        assertThat(p.getQuantity()).isEqualByComparingTo("6");
        assertThat(p.getReservedQuantity()).isEqualByComparingTo("2");
        assertThat(p.getAverageCost()).isEqualByComparingTo("100");
        assertThat(portfolio.getRealizedPnl()).isEqualByComparingTo("-40");
    }

    @Test
    void sellFillLargerThanPositionIsRefused() {
        holding("3", "100");
        assertThatThrownBy(() -> service.applyFill(USER, fill(FillRequest.Side.SELL, "5", "100", null), null))
                .isInstanceOf(InsufficientFundsException.class);
        verify(portfolios, never()).save(eq(portfolio));
    }

    // ---------- fees ----------

    @Test
    void buyFeeIsPaidFromCashAndBookedAsRealizedLoss() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("500.5")), null);   // 5 @ 100 + 0.10% fee

        var r = service.applyFill(USER, fill(FillRequest.Side.BUY, "5", "100", "500.5", "0.5"), null);

        assertThat(r.getCashBalance()).isEqualByComparingTo("499.5");   // 1000 - 500 - 0.5
        assertThat(r.getReservedCash()).isEqualByComparingTo("0");
        assertThat(r.getRealizedPnl()).isEqualByComparingTo("-0.5");
        assertThat(r.getFeesPaid()).isEqualByComparingTo("0.5");
        assertThat(store.get(0).getAverageCost()).isEqualByComparingTo("100");   // cost basis excludes fees
    }

    @Test
    void sellFeeComesOffTheProceedsAndTheProfit() {
        holding("10", "100");
        service.reserveShares(USER, new SharesRequest("AAPL", new BigDecimal("10")), null);

        var r = service.applyFill(USER, fill(FillRequest.Side.SELL, "10", "120", null, "0.24"), null);

        assertThat(r.getCashBalance()).isEqualByComparingTo("2199.76");   // 1000 + 1200 - 0.24
        assertThat(r.getRealizedPnl()).isEqualByComparingTo("199.76");
        assertThat(r.getFeesPaid()).isEqualByComparingTo("0.24");
    }

    @Test
    void retriedFillChargesTheFeeOnce() {
        service.applyFill(USER, fill(FillRequest.Side.BUY, "1", "100", "0", "0.1"), "exec-f");
        service.applyFill(USER, fill(FillRequest.Side.BUY, "1", "100", "0", "0.1"), "exec-f");

        assertThat(portfolio.getFeesPaid()).isEqualByComparingTo("0.1");
        assertThat(portfolio.getCashBalance()).isEqualByComparingTo("899.9");
    }

    // ---------- idempotency (callers retry until they succeed) ----------

    @Test
    void repeatedFillWithTheSameKeyIsAppliedOnce() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("500")), "reserve:o1");
        service.applyFill(USER, fill(FillRequest.Side.BUY, "5", "100", "500"), "exec-1");
        service.applyFill(USER, fill(FillRequest.Side.BUY, "5", "100", "500"), "exec-1");   // retry

        assertThat(portfolio.getCashBalance()).isEqualByComparingTo("500");
        assertThat(store.get(0).getQuantity()).isEqualByComparingTo("5");
    }

    @Test
    void repeatedReleaseCannotFreeAnotherOrdersReservation() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("300")), "reserve:a");
        service.reserveCash(USER, new CashRequest(new BigDecimal("200")), "reserve:b");
        service.releaseCash(USER, new CashRequest(new BigDecimal("300")), "release:a");
        service.releaseCash(USER, new CashRequest(new BigDecimal("300")), "release:a");   // retry

        assertThat(portfolio.getReservedCash()).isEqualByComparingTo("200");             // b still held
    }

    @Test
    void differentKeysAreIndependentAndNoKeyMeansNoDeduplication() {
        service.reserveCash(USER, new CashRequest(new BigDecimal("100")), "k1");
        service.reserveCash(USER, new CashRequest(new BigDecimal("100")), "k2");
        service.reserveCash(USER, new CashRequest(new BigDecimal("100")), null);
        service.reserveCash(USER, new CashRequest(new BigDecimal("100")), null);
        assertThat(portfolio.getReservedCash()).isEqualByComparingTo("400");
    }
}
