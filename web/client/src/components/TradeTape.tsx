import { fmtPrice, fmtQty, fmtTime } from '../lib/format';
import type { Trade } from '../lib/types';
import { Empty } from './ui';

/** Most recent trades. Green = a buyer paid the offer, red = a seller hit the bid. */
export function TradeTape({ trades }: { trades: Trade[] }) {
  if (!trades.length) return <Empty>No trades yet</Empty>;
  return (
    <div className="py-1">
      <div className="grid grid-cols-3 px-4 pb-1 text-right text-[10px] uppercase tracking-wider text-slate-500">
        <span className="text-left">Price</span>
        <span>Size</span>
        <span>Time</span>
      </div>
      {trades.slice(0, 40).map((t) => (
        <div key={t.id} className="grid grid-cols-3 px-4 py-[3px] text-right font-mono text-xs">
          <span className={`text-left ${t.side === 'SELL' ? 'text-down' : 'text-up'}`}>{fmtPrice(t.price)}</span>
          <span className="text-slate-300">{fmtQty(t.quantity)}</span>
          <span className="text-slate-500">{fmtTime(t.time)}</span>
        </div>
      ))}
    </div>
  );
}
