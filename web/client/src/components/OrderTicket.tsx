import { useEffect, useState, type FormEvent } from 'react';
import { api } from '../lib/api';
import { estimateMarket } from '../lib/book';
import { fmtMoney, fmtPrice, fmtQty } from '../lib/format';
import { buyReservation, fee, MAKER_FEE_RATE, onTick, TAKER_FEE_RATE, TICK_SIZE } from '../lib/rules';
import { inAuction } from '../lib/phase';
import type { Book, OrderType, Portfolio, Side } from '../lib/types';
import { ErrorNote } from './ui';

interface Props {
  symbol: string;
  book: Book;
  portfolio: Portfolio | null;
  pickedPrice: number | null;
  onPlaced: () => void;
}

/** Buy / sell form with a plain-language preview of what the order will do. */
export function OrderTicket({ symbol, book, portfolio, pickedPrice, onPlaced }: Props) {
  const [side, setSide] = useState<Side>('BUY');
  const [type, setType] = useState<OrderType>('MARKET');
  const [quantity, setQuantity] = useState('10');
  const [price, setPrice] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  // clicking a price in the book switches to a limit order at that price
  useEffect(() => {
    if (pickedPrice !== null) {
      setType('LIMIT');
      setPrice(pickedPrice.toFixed(2));
    }
  }, [pickedPrice]);

  // default limit price: the touch on our side
  useEffect(() => {
    if (type === 'LIMIT' && !price) {
      const p = side === 'BUY' ? book.bids[0]?.price : book.asks[0]?.price;
      if (p) setPrice(p.toFixed(2));
    }
  }, [type, side, book, price]);

  useEffect(() => {
    setPrice('');
    setNotice(null);
    setError(null);
  }, [symbol]);

  const qty = Math.floor(Number(quantity));
  const limit = Number(price);
  const position = portfolio?.positions.find((p) => p.symbol === symbol);
  const ownedAvailable = position?.availableQuantity ?? 0;

  const estimate =
    type === 'MARKET'
      ? estimateMarket(book, side, qty > 0 ? qty : 0)
      : { filled: qty, notional: qty * limit, avgPrice: limit };
  const thinBook = type === 'MARKET' && qty > 0 && estimate.filled < qty;

  const problem =
    !(qty > 0) ? 'Enter a quantity'
    : type === 'MARKET' && inAuction(book) ? 'Market orders are refused during an auction or halt: use a limit order'
    : type === 'LIMIT' && !(limit > 0) ? 'Enter a limit price'
    : type === 'LIMIT' && !onTick(limit) ? `Prices go in steps of ${fmtPrice(TICK_SIZE)}`
    : side === 'SELL' && qty > ownedAvailable ? `You can sell up to ${fmtQty(ownedAvailable)} ${symbol}`
    : side === 'BUY' && portfolio && buyReservation(estimate.notional) > portfolio.availableCash ? 'Not enough available cash'
    : null;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (problem) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const o = await api.placeOrder({ symbol, side, type, quantity: qty, ...(type === 'LIMIT' ? { price: limit } : {}) });
      setNotice(`${side === 'BUY' ? 'Buy' : 'Sell'} order sent: ${fmtQty(o.quantity)} ${symbol}${type === 'LIMIT' ? ` at ${fmtPrice(limit)}` : ' at market'}`);
      onPlaced();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Order failed');
    } finally {
      setBusy(false);
    }
  }

  const toggle = (active: boolean, activeCls: string) =>
    `flex-1 rounded-md py-1.5 text-sm font-semibold transition ${active ? activeCls : 'text-slate-400 hover:text-slate-200'}`;

  return (
    <form onSubmit={submit} className="flex flex-col gap-3 p-4">
      <div className="flex gap-1 rounded-lg bg-slate-950 p-1">
        <button type="button" onClick={() => setSide('BUY')} className={toggle(side === 'BUY', 'bg-up text-slate-950')}>Buy</button>
        <button type="button" onClick={() => setSide('SELL')} className={toggle(side === 'SELL', 'bg-down text-slate-950')}>Sell</button>
      </div>

      <div className="flex gap-1 rounded-lg bg-slate-950 p-1">
        <button type="button" onClick={() => setType('MARKET')} className={toggle(type === 'MARKET', 'bg-slate-700 text-white')}>Market</button>
        <button type="button" onClick={() => setType('LIMIT')} className={toggle(type === 'LIMIT', 'bg-slate-700 text-white')}>Limit</button>
      </div>
      <p className="text-xs leading-relaxed text-slate-500">
        {type === 'MARKET'
          ? `Trades immediately at the best prices available now.`
          : side === 'BUY'
            ? `Buys only at your price or lower. If nobody sells that low yet, the order waits in the book.`
            : `Sells only at your price or higher. If nobody buys that high yet, the order waits in the book.`}
      </p>

      <label className="flex flex-col gap-1 text-xs text-slate-400">
        Quantity
        <input
          inputMode="numeric"
          value={quantity}
          onChange={(e) => setQuantity(e.target.value.replace(/[^0-9]/g, ''))}
          className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-slate-100 outline-none focus:border-slate-500"
        />
      </label>

      {type === 'LIMIT' && (
        <label className="flex flex-col gap-1 text-xs text-slate-400">
          Limit price
          <input
            inputMode="decimal"
            value={price}
            onChange={(e) => setPrice(e.target.value.replace(/[^0-9.]/g, ''))}
            className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-slate-100 outline-none focus:border-slate-500"
          />
        </label>
      )}

      <dl className="space-y-1 rounded-lg bg-slate-950/60 px-3 py-2 text-xs">
        <div className="flex justify-between">
          <dt className="text-slate-500">{type === 'MARKET' ? 'Estimated' : 'Order'} {side === 'BUY' ? 'cost' : 'proceeds'}</dt>
          <dd className="font-mono text-slate-200">{fmtMoney(estimate.notional)}</dd>
        </div>
        <div className="flex justify-between" title="Exchange fee: 0.10% if the order trades straight away (taker), 0.02% if it rests in the book and someone trades against it (maker)">
          <dt className="text-slate-500">
            Fee {type === 'MARKET' ? '(0.10%)' : '(0.02–0.10%)'}
          </dt>
          <dd className="font-mono text-slate-200">
            {type === 'MARKET'
              ? fmtMoney(fee(estimate.notional, TAKER_FEE_RATE))
              : `${fmtMoney(fee(estimate.notional, MAKER_FEE_RATE))} – ${fmtMoney(fee(estimate.notional, TAKER_FEE_RATE))}`}
          </dd>
        </div>
        {type === 'MARKET' && (
          <div className="flex justify-between">
            <dt className="text-slate-500">Average price</dt>
            <dd className="font-mono text-slate-200">{fmtPrice(estimate.avgPrice)}</dd>
          </div>
        )}
        <div className="flex justify-between">
          <dt className="text-slate-500">{side === 'BUY' ? 'Available cash' : `Available ${symbol}`}</dt>
          <dd className="font-mono text-slate-200">
            {side === 'BUY' ? fmtMoney(portfolio?.availableCash) : fmtQty(ownedAvailable)}
          </dd>
        </div>
      </dl>
      {thinBook && (
        <p className="text-xs text-amber-300">
          The visible book only has {fmtQty(estimate.filled)} available; the rest may not fill and will be cancelled.
        </p>
      )}

      <button
        type="submit"
        disabled={busy || !!problem}
        className={`rounded-lg py-2.5 text-sm font-bold text-slate-950 transition disabled:cursor-not-allowed disabled:opacity-40 ${side === 'BUY' ? 'bg-up hover:brightness-110' : 'bg-down hover:brightness-110'}`}
      >
        {busy ? 'Sending…' : problem ?? `${side === 'BUY' ? 'Buy' : 'Sell'} ${qty > 0 ? fmtQty(qty) : ''} ${symbol}`}
      </button>
      <ErrorNote message={error} />
      {notice && <p className="text-xs text-up">{notice}</p>}
    </form>
  );
}
