package tradeexchange.simulator.backtest;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BacktestMetricsTest {

    private static BacktestMetrics of(double... equity) {
        return BacktestMetrics.compute(equity[0], equity, equity.length - 1, 1, 0, 0, 0, 0, 0, 0, Map.of());
    }

    @Test
    void returnAndPnl() {
        BacktestMetrics m = of(100, 105, 110);
        assertThat(m.totalPnl()).isEqualTo(10);
        assertThat(m.totalReturnPct()).isEqualTo(10);
    }

    @Test
    void maxDrawdownIsTheWorstFallFromAPeak() {
        // peak 120 -> trough 90 = 25%, later dip 130 -> 117 = 10%
        BacktestMetrics m = of(100, 120, 90, 130, 117);
        assertThat(m.maxDrawdownPct()).isEqualTo(25);
    }

    @Test
    void flatEquityHasNoDrawdownAndNoSharpe() {
        BacktestMetrics m = of(100, 100, 100, 100);
        assertThat(m.maxDrawdownPct()).isZero();
        assertThat(m.sharpe()).isNull();          // zero volatility: undefined
        assertThat(m.annualVolatilityPct()).isZero();
    }

    @Test
    void steadyGainsHavePositiveSharpe() {
        BacktestMetrics m = of(100, 100.1, 100.25, 100.3, 100.5, 100.55);
        assertThat(m.sharpe()).isPositive();
    }

    @Test
    void winRateComesFromClosingSells() {
        BacktestMetrics m = BacktestMetrics.compute(100, new double[]{100, 101}, 1, 1, 5, 0, 0, 10, 3, 1, Map.of());
        assertThat(m.winRatePct()).isEqualTo(75);
        BacktestMetrics none = of(100, 100);
        assertThat(none.winRatePct()).isNull();
    }

    @Test
    void equityCurveIsDownsampledButKeepsTheEnds() {
        double[] eq = new double[10_001];
        for (int i = 0; i < eq.length; i++) eq[i] = 100 + i;
        var curve = BacktestMetrics.curve(eq, 10_000);
        assertThat(curve.size()).isLessThanOrEqualTo(BacktestMetrics.MAX_CURVE_POINTS);
        assertThat(curve.get(0).tick()).isZero();
        assertThat(curve.get(curve.size() - 1).tick()).isEqualTo(10_000);
        assertThat(curve.get(curve.size() - 1).equity()).isEqualTo(10_100);
    }
}
