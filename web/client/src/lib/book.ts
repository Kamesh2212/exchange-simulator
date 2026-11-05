// Order-book maths for the ladder and the order ticket. Pure — see book.test.ts.
import type { Book, Level, Side } from './types';

export interface LadderRow extends Level {
  cumulative: number; // running total from the best price outward
  depthPct: number;   // 0..100, bar width relative to the deepest side
}

/** Adds running totals and bar widths; both sides share one scale so they're comparable. */
export function ladder(book: Book): { bids: LadderRow[]; asks: LadderRow[] } {
  const withCum = (levels: Level[]) => {
    let cum = 0;
    return levels.map((l) => ({ ...l, cumulative: (cum += l.quantity) }));
  };
  const bids = withCum(book.bids);
  const asks = withCum(book.asks);
  const max = Math.max(bids.at(-1)?.cumulative ?? 0, asks.at(-1)?.cumulative ?? 0, 1);
  const pct = (r: { cumulative: number }) => (r.cumulative / max) * 100;
  return {
    bids: bids.map((r) => ({ ...r, depthPct: pct(r) })),
    asks: asks.map((r) => ({ ...r, depthPct: pct(r) })),
  };
}

export function spread(book: Book): { spread: number; mid: number } | null {
  const bid = book.bids[0]?.price;
  const ask = book.asks[0]?.price;
  if (bid === undefined || ask === undefined) return null;
  return { spread: Math.round((ask - bid) * 100) / 100, mid: (ask + bid) / 2 };
}

/**
 * What a MARKET order of `quantity` would cost (BUY, walking the asks) or raise (SELL, walking
 * the bids) against the visible book. `filled` < quantity means the visible book is too thin.
 */
export function estimateMarket(book: Book, side: Side, quantity: number): { filled: number; notional: number; avgPrice: number | null } {
  const levels = side === 'BUY' ? book.asks : book.bids;
  let remaining = quantity;
  let notional = 0;
  for (const l of levels) {
    if (remaining <= 0) break;
    const take = Math.min(remaining, l.quantity);
    notional += take * l.price;
    remaining -= take;
  }
  const filled = quantity - remaining;
  return { filled, notional, avgPrice: filled > 0 ? notional / filled : null };
}
