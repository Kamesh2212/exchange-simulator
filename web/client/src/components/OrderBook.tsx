import { ladder, spread as spreadOf } from '../lib/book';
import { fmtPrice, fmtQty } from '../lib/format';
import type { Book } from '../lib/types';
import { Empty } from './ui';

/**
 * Depth ladder: asks (sellers) on top, best ask nearest the middle; bids (buyers) below.
 * Bars show cumulative size. Clicking a price fills it into the order ticket.
 */
export function OrderBook({ book, onPick }: { book: Book; onPick?: (price: number) => void }) {
  const { bids, asks } = ladder(book);
  const s = spreadOf(book);

  if (!bids.length && !asks.length) return <Empty>No resting orders yet</Empty>;

  const Row = ({ price, quantity, cumulative, depthPct, side }: {
    price: number; quantity: number; cumulative: number; depthPct: number; side: 'bid' | 'ask';
  }) => (
    <button
      type="button"
      onClick={() => onPick?.(price)}
      title="Use this price in the order ticket"
      className="relative grid w-full grid-cols-3 px-4 py-[3px] text-right font-mono text-xs hover:bg-slate-800/70"
    >
      <span
        className={`absolute inset-y-0 right-0 ${side === 'bid' ? 'bg-up/10' : 'bg-down/10'}`}
        style={{ width: `${depthPct}%` }}
      />
      <span className={`relative text-left ${side === 'bid' ? 'text-up' : 'text-down'}`}>{fmtPrice(price)}</span>
      <span className="relative text-slate-200">{fmtQty(quantity)}</span>
      <span className="relative text-slate-500">{fmtQty(cumulative)}</span>
    </button>
  );

  return (
    <div className="flex flex-col py-1">
      <div className="grid grid-cols-3 px-4 pb-1 text-right text-[10px] uppercase tracking-wider text-slate-500">
        <span className="text-left">Price</span>
        <span>Size</span>
        <span>Total</span>
      </div>
      {[...asks].reverse().map((l) => <Row key={`a${l.price}`} {...l} side="ask" />)}
      <div className="my-1 flex items-center justify-between border-y border-slate-800 bg-slate-950/50 px-4 py-1.5 text-xs">
        <span className="text-slate-400">Spread</span>
        <span className="font-mono text-slate-200">{s ? fmtPrice(s.spread) : '—'}</span>
        <span className="text-slate-500">mid {s ? fmtPrice(s.mid) : '—'}</span>
      </div>
      {bids.map((l) => <Row key={`b${l.price}`} {...l} side="bid" />)}
    </div>
  );
}
