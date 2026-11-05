import { describe, expect, it } from 'vitest';
import { fmtMoney, fmtPct, fmtPrice, fmtQty, fmtSignedMoney, isWorking, statusLabel, tone } from './format';

describe('formatting', () => {
  it('formats money in pounds with two decimals', () => {
    expect(fmtMoney(100000)).toBe('£100,000.00');
    expect(fmtMoney(null)).toBe('—');
  });

  it('signs money and percentages so direction is obvious', () => {
    expect(fmtSignedMoney(12.3)).toBe('+£12.30');
    expect(fmtSignedMoney(-4)).toBe('-£4.00');
    expect(fmtSignedMoney(0)).toBe('£0.00');
    expect(fmtPct(1.25)).toBe('+1.25%');
    expect(fmtPct(-0.4)).toBe('-0.40%');
  });

  it('formats prices and quantities', () => {
    expect(fmtPrice(189.5)).toBe('189.50');
    expect(fmtQty(1234)).toBe('1,234');
    expect(fmtPrice(undefined)).toBe('—');
    expect(fmtQty(Number.NaN)).toBe('—');
  });

  it('colours gains and losses', () => {
    expect(tone(5)).toBe('text-up');
    expect(tone(-5)).toBe('text-down');
    expect(tone(0)).toBe('text-slate-300');
  });

  it('labels order statuses in plain words', () => {
    expect(statusLabel('EXECUTING')).toBe('Working');
    expect(statusLabel('FAILED')).toBe('Rejected');
    expect(isWorking('PARTIALLY_FILLED')).toBe(true);
    expect(isWorking('FILLED')).toBe(false);
  });
});
