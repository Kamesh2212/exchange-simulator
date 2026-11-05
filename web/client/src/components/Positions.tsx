import { fmtMoney, fmtPct, fmtPrice, fmtQty, fmtSignedMoney, tone } from '../lib/format';
import type { Position } from '../lib/types';
import { Empty } from './ui';

/** Holdings with their value and unrealized profit/loss at the current price. */
export function PositionsTable({ positions, onSelect }: { positions: Position[]; onSelect?: (symbol: string) => void }) {
  if (!positions.length) return <Empty>You don't own any shares yet</Empty>;
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-xs">
        <thead className="text-[10px] uppercase tracking-wider text-slate-500">
          <tr className="text-right">
            <th className="px-4 py-2 text-left font-medium">Symbol</th>
            <th className="px-2 py-2 font-medium" title="Shares held (shares reserved for open sell orders in brackets)">Qty</th>
            <th className="px-2 py-2 font-medium" title="Average price you paid">Avg cost</th>
            <th className="px-2 py-2 font-medium">Price</th>
            <th className="px-2 py-2 font-medium">Value</th>
            <th className="px-4 py-2 font-medium" title="Profit or loss if you sold everything at the current price">Unrealized P&amp;L</th>
          </tr>
        </thead>
        <tbody className="font-mono">
          {positions.map((p) => (
            <tr
              key={p.symbol}
              onClick={() => onSelect?.(p.symbol)}
              className={`border-t border-slate-800/70 text-right ${onSelect ? 'cursor-pointer hover:bg-slate-800/40' : ''}`}
            >
              <td className="px-4 py-1.5 text-left font-sans font-semibold text-slate-200">{p.symbol}</td>
              <td className="px-2 py-1.5 text-slate-200">
                {fmtQty(p.quantity)}
                {p.reservedQuantity > 0 && <span className="text-slate-500"> ({fmtQty(p.reservedQuantity)})</span>}
              </td>
              <td className="px-2 py-1.5 text-slate-400">{fmtPrice(p.averageCost)}</td>
              <td className="px-2 py-1.5 text-slate-200">{fmtPrice(p.currentPrice)}</td>
              <td className="px-2 py-1.5 text-slate-200">{fmtMoney(p.marketValue)}</td>
              <td className={`px-4 py-1.5 ${tone(p.unrealizedPnl)}`}>
                {fmtSignedMoney(p.unrealizedPnl)} <span className="text-[11px] opacity-80">{fmtPct(p.unrealizedPnlPercent)}</span>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
