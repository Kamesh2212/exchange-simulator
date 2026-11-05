import { describe, expect, it } from 'vitest';
import { buyReservation, fee, isPreFees, MAKER_FEE_RATE, onTick, TAKER_FEE_RATE } from './rules';

describe('fees', () => {
  it('charges the maker and taker rates on the traded value', () => {
    expect(fee(10_000, TAKER_FEE_RATE)).toBe(10);
    expect(fee(10_000, MAKER_FEE_RATE)).toBe(2);
  });

  it('rounds to the penny', () => {
    expect(fee(1234.56, TAKER_FEE_RATE)).toBe(1.23);
  });

  it('a buy reserves its worst-case fee on top of the cost', () => {
    expect(buyReservation(1000)).toBeCloseTo(1001, 6);
  });
});

describe('tick size', () => {
  it('accepts whole pennies, including ones floating point cannot represent exactly', () => {
    expect(onTick(189.35)).toBe(true);
    expect(onTick(0.1 + 0.2)).toBe(true);
    expect(onTick(100)).toBe(true);
  });

  it('rejects fractions of a penny', () => {
    expect(onTick(189.355)).toBe(false);
  });
});

describe('pre-fee backtests', () => {
  it('are the ones without a feesPaid figure', () => {
    expect(isPreFees({})).toBe(true);
    expect(isPreFees({ feesPaid: null })).toBe(true);
    expect(isPreFees({ feesPaid: 0 })).toBe(false);
    expect(isPreFees({ feesPaid: 12.5 })).toBe(false);
  });
});
