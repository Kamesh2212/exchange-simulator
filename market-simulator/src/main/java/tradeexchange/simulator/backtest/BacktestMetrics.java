package tradeexchange.simulator.backtest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Performance statistics for a finished (or in-progress) backtest.
 *
 * Returns are measured on equity sampled once per simulated minute. Sharpe and volatility are
 * annualised assuming 252 trading days of 390 minutes (a US equity session), with a zero
 * risk-free rate — enough to compare strategies with each other, not a promise about reality.
 * Realized P&L and equity are after exchange fees; {@code feesPaid} is their total.
 */
public record BacktestMetrics(
        double startingCash,
        double finalEquity,
        double totalPnl,
        double totalReturnPct,
        double maxDrawdownPct,
        Double sharpe,
        Double annualVolatilityPct,
        double realizedPnl,
        double unrealizedPnl,
        double feesPaid,
        long fills,
        int winningSells,
        int losingSells,
        Double winRatePct,
        Map<String, Double> buyAndHoldReturnPct,
        long ticks,
        double simulatedMinutes,
        List<Point> equityCurve) {

    public record Point(long tick, double equity) {}

    static final double MINUTES_PER_YEAR = 252 * 390;
    static final int MAX_CURVE_POINTS = 500;

    /**
     * @param equity       equity after each tick; equity[0] is the starting value
     * @param ticks        how many entries of {@code equity} (after [0]) are filled
     * @param ticksPerMinute simulated ticks in one minute (60_000 / tick length in ms)
     */
    public static BacktestMetrics compute(double startingCash, double[] equity, int ticks, double ticksPerMinute,
                                          double realizedPnl, double unrealizedPnl, double feesPaid, long fills,
                                          int winningSells, int losingSells, Map<String, Double> buyAndHold) {
        double end = equity[ticks];

        // max drawdown: largest fall from a running peak
        double peak = equity[0];
        double maxDd = 0;
        for (int i = 0; i <= ticks; i++) {
            peak = Math.max(peak, equity[i]);
            if (peak > 0) maxDd = Math.max(maxDd, (peak - equity[i]) / peak);
        }

        // per-minute returns -> annualised Sharpe / volatility
        int step = Math.max(1, (int) Math.round(ticksPerMinute));
        List<Double> returns = new ArrayList<>();
        for (int i = step; i <= ticks; i += step) {
            double prev = equity[i - step];
            if (prev > 0) returns.add(equity[i] / prev - 1);
        }
        Double sharpe = null;
        Double vol = null;
        if (returns.size() >= 2) {
            double mean = returns.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double var = returns.stream().mapToDouble(r -> (r - mean) * (r - mean)).sum() / (returns.size() - 1);
            double sd = Math.sqrt(var);
            vol = round(sd * Math.sqrt(MINUTES_PER_YEAR) * 100);
            sharpe = sd > 0 ? round(mean / sd * Math.sqrt(MINUTES_PER_YEAR)) : null;
        }

        int sells = winningSells + losingSells;
        return new BacktestMetrics(
                startingCash,
                round(end),
                round(end - startingCash),
                round((end / startingCash - 1) * 100),
                round(maxDd * 100),
                sharpe,
                vol,
                round(realizedPnl),
                round(unrealizedPnl),
                round(feesPaid),
                fills,
                winningSells,
                losingSells,
                sells == 0 ? null : round(100.0 * winningSells / sells),
                buyAndHold,
                ticks,
                round(ticks / ticksPerMinute),
                curve(equity, ticks));
    }

    /** At most MAX_CURVE_POINTS evenly spaced points, always including the first and last. */
    static List<Point> curve(double[] equity, int ticks) {
        List<Point> out = new ArrayList<>();
        int stride = Math.max(1, (int) Math.ceil(ticks / (double) (MAX_CURVE_POINTS - 1)));
        for (int i = 0; i < ticks; i += stride) out.add(new Point(i, round(equity[i])));
        out.add(new Point(ticks, round(equity[ticks])));
        return out;
    }

    static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
