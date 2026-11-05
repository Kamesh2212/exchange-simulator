// Helpers for the Backtests page. Pure — see backtests.test.ts.
import type { BacktestMetrics } from './types';

/** Distinct, colour-blind-friendly-ish series colours for comparing runs. */
export const SERIES_COLORS = ['#38bdf8', '#f472b6', '#facc15', '#a78bfa', '#34d399', '#fb923c'];
export const MAX_COMPARE = SERIES_COLORS.length;

export const DURATIONS = [
  { seconds: 900, label: '15 minutes' },
  { seconds: 3600, label: '1 hour' },
  { seconds: 14400, label: '4 hours' },
];

const TICK_SECONDS = 0.25;

/**
 * Equity curve as % return over simulated time, so runs with different starting cash or
 * lengths share one axis. Times are seconds from the start (the chart shows them as hh:mm:ss).
 */
export function returnSeries(m: BacktestMetrics): { time: number; value: number }[] {
  const start = m.startingCash || 1;
  const seen = new Set<number>();
  const out: { time: number; value: number }[] = [];
  for (const p of m.equityCurve ?? []) {
    const time = Math.round(p.tick * TICK_SECONDS);
    if (seen.has(time)) continue; // the chart needs strictly increasing times
    seen.add(time);
    out.push({ time, value: Math.round(((p.equity / start - 1) * 100) * 1000) / 1000 });
  }
  return out;
}

/** "1h", "15m", "4h" from simulated minutes. */
export function durationLabel(minutes: number): string {
  if (minutes >= 60 && minutes % 60 === 0) return `${minutes / 60}h`;
  return `${Math.round(minutes)}m`;
}

/** Did the run beat buying and holding its symbol (or the average across symbols)? */
export function versusBuyAndHold(m: BacktestMetrics, symbol: string | null): number | null {
  const bh = m.buyAndHoldReturnPct ?? {};
  const ref = symbol && bh[symbol] !== undefined
    ? bh[symbol]
    : Object.values(bh).length
      ? Object.values(bh).reduce((a, b) => a + b, 0) / Object.values(bh).length
      : null;
  return ref === null ? null : Math.round((m.totalReturnPct - ref) * 100) / 100;
}
