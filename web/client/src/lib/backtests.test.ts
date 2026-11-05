import { describe, expect, it } from 'vitest';
import { durationLabel, returnSeries, versusBuyAndHold } from './backtests';
import type { BacktestMetrics } from './types';

const base = {
  startingCash: 100_000,
  totalReturnPct: 2,
  buyAndHoldReturnPct: { AAPL: -1, MSFT: 3 },
} as unknown as BacktestMetrics;

describe('returnSeries', () => {
  it('turns equity into % return over simulated seconds', () => {
    const s = returnSeries({ ...base, equityCurve: [{ tick: 0, equity: 100_000 }, { tick: 240, equity: 101_000 }, { tick: 480, equity: 99_500 }] });
    expect(s).toEqual([{ time: 0, value: 0 }, { time: 60, value: 1 }, { time: 120, value: -0.5 }]);
  });

  it('drops points that land on the same second (the chart needs increasing times)', () => {
    const s = returnSeries({ ...base, equityCurve: [{ tick: 0, equity: 1 }, { tick: 1, equity: 1 }, { tick: 2, equity: 1 }, { tick: 4, equity: 1 }] });
    expect(s.map((p) => p.time)).toEqual([0, 1]);
  });

  it('handles a missing curve', () => {
    expect(returnSeries(base)).toEqual([]);
  });
});

describe('durationLabel', () => {
  it('uses hours when whole, else minutes', () => {
    expect(durationLabel(60)).toBe('1h');
    expect(durationLabel(240)).toBe('4h');
    expect(durationLabel(15)).toBe('15m');
  });
});

describe('versusBuyAndHold', () => {
  it('compares with the run symbol', () => {
    expect(versusBuyAndHold(base, 'AAPL')).toBe(3);
  });

  it('falls back to the average across symbols (e.g. SDK runs)', () => {
    expect(versusBuyAndHold(base, null)).toBe(1);
  });

  it('is null without a benchmark', () => {
    expect(versusBuyAndHold({ ...base, buyAndHoldReturnPct: {} }, null)).toBeNull();
  });
});
