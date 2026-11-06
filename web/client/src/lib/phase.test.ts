import { describe, expect, it } from 'vitest';
import { inAuction, phaseInfo } from './phase';

const book = { symbol: 'AAPL', bids: [], asks: [] };

describe('trading phase', () => {
  it('says nothing while trading continuously (or before any phase is known)', () => {
    expect(phaseInfo(book, 0)).toBeNull();
    expect(phaseInfo({ ...book, phase: 'CONTINUOUS' }, 0)).toBeNull();
    expect(inAuction({ phase: 'CONTINUOUS' })).toBe(false);
  });

  it('counts down the opening auction', () => {
    const info = phaseInfo({ ...book, phase: 'OPENING_AUCTION', phaseEndsAt: 10_500 }, 1_000);
    expect(info?.title).toBe('Opening auction');
    expect(info?.secondsLeft).toBe(10);
    expect(info?.halted).toBe(false);
    expect(inAuction({ phase: 'OPENING_AUCTION' })).toBe(true);
  });

  it('explains a halt with its reason and never counts below zero', () => {
    const info = phaseInfo({ ...book, phase: 'HALTED', phaseEndsAt: 1_000, phaseReason: 'price moved 5.3% within 60 s, 100 to 105.3' }, 5_000);
    expect(info?.title).toBe('Trading halted');
    expect(info?.detail).toContain('Price moved 5.3%');
    expect(info?.secondsLeft).toBe(0);
    expect(info?.halted).toBe(true);
  });
});
