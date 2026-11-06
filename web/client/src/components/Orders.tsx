import { useState } from 'react';
import { api } from '../lib/api';
import { fmtMoney, fmtPrice, fmtQty, isWorking, statusLabel } from '../lib/format';
import { typeLabel } from '../lib/orderForm';
import type { Order } from '../lib/types';
import { Empty, SideBadge } from './ui';

const STATUS_TONE: Record<string, string> = {
  FILLED: 'text-up',
  FAILED: 'text-down',
  CANCELLED: 'text-slate-500',
  PENDING_CANCEL: 'text-amber-300',
  PARTIALLY_FILLED: 'text-sky-300',
  EXECUTING: 'text-sky-300',
};

/** Orders table; working orders get a Cancel button. */
export function OrdersTable({ orders, onChange, compact = false }: {
  orders: Order[];
  onChange: () => void;
  compact?: boolean;
}) {
  const [cancelling, setCancelling] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  if (!orders.length) return <Empty>No orders yet</Empty>;

  async function cancel(id: string) {
    setCancelling(id);
    setError(null);
    try {
      await api.cancelOrder(id);
      onChange();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Cancel failed');
    } finally {
      setCancelling(null);
    }
  }

  return (
    <div className="overflow-x-auto">
      {error && <div className="px-4 pt-2 text-xs text-down">{error}</div>}
      <table className="w-full text-xs">
        <thead className="text-[10px] uppercase tracking-wider text-slate-500">
          <tr className="text-right">
            <th className="px-4 py-2 text-left font-medium">Symbol</th>
            <th className="px-2 py-2 text-left font-medium">Side</th>
            {!compact && <th className="px-2 py-2 text-left font-medium">Type</th>}
            <th className="px-2 py-2 font-medium">Filled / Qty</th>
            <th className="px-2 py-2 font-medium">Limit</th>
            <th className="px-2 py-2 font-medium">Avg fill</th>
            {!compact && <th className="px-2 py-2 font-medium" title="Exchange fees charged on this order's fills">Fees</th>}
            <th className="px-2 py-2 text-left font-medium">Status</th>
            {!compact && <th className="px-2 py-2 font-medium">Time</th>}
            <th className="px-4 py-2" />
          </tr>
        </thead>
        <tbody className="font-mono">
          {orders.map((o) => (
            <tr key={o.id} className="border-t border-slate-800/70 text-right">
              <td className="px-4 py-1.5 text-left font-sans font-semibold text-slate-200">{o.symbol}</td>
              <td className="px-2 py-1.5 text-left"><SideBadge side={o.side} /></td>
              {!compact && <td className="px-2 py-1.5 text-left font-sans text-slate-400">{typeLabel(o)}</td>}
              <td className="px-2 py-1.5 text-slate-300">{fmtQty(o.filledQuantity)} / {fmtQty(o.quantity)}</td>
              <td className="px-2 py-1.5 text-slate-400" title={o.stopPrice ? `Waits for a trade at ${fmtPrice(o.stopPrice)}` : undefined}>
                {o.price ? fmtPrice(o.price) : 'market'}
                {compact && o.stopPrice ? <span className="text-amber-300"> · stop {fmtPrice(o.stopPrice)}</span> : null}
              </td>
              <td className="px-2 py-1.5 text-slate-200">{fmtPrice(o.executedPrice)}</td>
              {!compact && <td className="px-2 py-1.5 text-slate-400">{o.feesPaid ? fmtMoney(o.feesPaid) : '—'}</td>}
              <td className={`px-2 py-1.5 text-left font-sans ${STATUS_TONE[o.status] ?? 'text-slate-300'}`} title={o.failureReason ?? undefined}>
                {statusLabel(o.status)}
                {o.status === 'FAILED' && o.failureReason ? ` · ${o.failureReason}` : ''}
              </td>
              {!compact && (
                <td className="px-2 py-1.5 text-slate-500">{new Date(o.createdAt).toLocaleTimeString('en-GB', { hour12: false })}</td>
              )}
              <td className="px-4 py-1.5">
                {isWorking(o.status) && o.status !== 'PENDING_CANCEL' && (
                  <button
                    onClick={() => cancel(o.id)}
                    disabled={cancelling === o.id}
                    className="rounded border border-slate-700 px-2 py-0.5 font-sans text-[11px] text-slate-300 hover:border-down hover:text-down disabled:opacity-50"
                  >
                    {cancelling === o.id ? '…' : 'Cancel'}
                  </button>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
