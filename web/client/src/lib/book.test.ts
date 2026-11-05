import { describe, expect, it } from 'vitest';
import { estimateMarket, ladder, spread } from './book';
import type { Book } from './types';

const book: Book = {
  symbol: 'AAPL',
  bids: [
    { price: 99.9, quantity: 10, orders: 1 },
    { price: 99.8, quantity: 30, orders: 2 },
  ],
  asks: [
    { price: 100.1, quantity: 5, orders: 1 },
    { price: 100.2, quantity: 15, orders: 1 },
    { price: 100.5, quantity: 100, orders: 3 },
  ],
};

describe('ladder', () => {
  it('adds running totals from the best price outward', () => {
    const { bids, asks } = ladder(book);
    expect(bids.map((r) => r.cumulative)).toEqual([10, 40]);
    expect(asks.map((r) => r.cumulative)).toEqual([5, 20, 120]);
  });

  it('scales both sides against the deepest cumulative size', () => {
    const { bids, asks } = ladder(book);
    expect(asks[2].depthPct).toBe(100);
    expect(bids[1].depthPct).toBeCloseTo((40 / 120) * 100);
  });

  it('handles an empty book', () => {
    expect(ladder({ symbol: 'X', bids: [], asks: [] })).toEqual({ bids: [], asks: [] });
  });
});

describe('spread', () => {
  it('is ask minus bid, with the mid between them', () => {
    expect(spread(book)).toEqual({ spread: 0.2, mid: 100 });
  });

  it('is null when a side is empty', () => {
    expect(spread({ ...book, asks: [] })).toBeNull();
  });
});

describe('estimateMarket', () => {
  it('walks the asks for a buy', () => {
    const e = estimateMarket(book, 'BUY', 12);
    expect(e.filled).toBe(12);
    expect(e.notional).toBeCloseTo(5 * 100.1 + 7 * 100.2);
    expect(e.avgPrice).toBeCloseTo((5 * 100.1 + 7 * 100.2) / 12);
  });

  it('walks the bids for a sell', () => {
    const e = estimateMarket(book, 'SELL', 15);
    expect(e.notional).toBeCloseTo(10 * 99.9 + 5 * 99.8);
  });

  it('reports a shortfall when the visible book is too thin', () => {
    const e = estimateMarket(book, 'SELL', 100);
    expect(e.filled).toBe(40);
  });

  it('returns no average price for zero quantity', () => {
    expect(estimateMarket(book, 'BUY', 0).avgPrice).toBeNull();
  });
});
