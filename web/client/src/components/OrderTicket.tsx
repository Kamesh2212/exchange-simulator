import { useEffect, useState, type FormEvent } from 'react';
import { api } from '../lib/api';
import { estimateMarket } from '../lib/book';
import { fmtMoney, fmtPrice, fmtQty } from '../lib/format';
import { buyReservation, fee, MAKER_FEE_RATE, onTick, TAKER_FEE_RATE, TICK_SIZE } from '../lib/rules';
import { inAuction } from '../lib/phase';
import {
  explain, needsLimitPrice, needsStopPrice, ORDER_TYPES, orderRequest, stopNote, TIME_IN_FORCE,
} from '../lib/orderForm';
import type { Book, OrderType, Portfolio, Side, TimeInForce } from '../lib/types';
import { ErrorNote } from './ui';

interface Props {
  symbol: string;
  book: Book;
  portfolio: Portfolio | null;
  pickedPrice: number | null;
  lastPrice?: number | null;
  onPlaced: () => void;
}

const inputCls =
  'rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-slate-100 outline-none focus:border-slate-500';

/** Buy / sell form with a plain-language preview of what the order will do. */
export function OrderTicket({ symbol, book, portfolio, pickedPrice, lastPrice = null, onPlaced }: Props) {
  const [side, setSide] = useState<Side>('BUY');
  const [type, setType] = useState<OrderType>('MARKET');
  const [tif, setTif] = useState<TimeInForce>('GTC');
  const [quantity, setQuantity] = useState('10');
  const [price, setPrice] = useState('');
  const [stopPrice, setStopPrice] = useState('');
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
    if (needsLimitPrice(type) && !price) {
      const p = side === 'BUY' ? book.bids[0]?.price : book.asks[0]?.price;
      if (p) setPrice(p.toFixed(2));
    }
  }, [type, side, book, price]);

  useEffect(() => {
    setPrice('');
    setStopPrice('');
    setNotice(null);
    setError(null);
  }, [symbol]);

  const qty = Math.floor(Number(quantity));
  const limit = Number(price);
  const stop = Number(stopPrice);
  const position = portfolio?.positions.find((p) => p.symbol === symbol);
  const ownedAvailable = position?.availableQuantity ?? 0;
  const immediate = type === 'MARKET' || (type === 'LIMIT' && tif !== 'GTC');

  // what it may cost: market orders from the visible book, stops at their stop price
  const estimate =
    type === 'MARKET'
      ? estimateMarket(book, side, qty > 0 ? qty : 0)
      : type === 'STOP'
        ? { filled: qty, notional: qty * stop, avgPrice: stop }
        : { filled: qty, notional: qty * limit, avgPrice: limit };
  const thinBook = type === 'MARKET' && qty > 0 && estimate.filled < qty;

  const problem =
    !(qty > 0) ? 'Enter a quantity'
    : inAuction(book) && immediate ? 'Orders that must trade now are refused during an auction or halt'
    : needsStopPrice(type) && !(stop > 0) ? 'Enter a stop price'
    : needsStopPrice(type) && !onTick(stop) ? `Stop prices go in steps of ${fmtPrice(TICK_SIZE)}`
    : needsLimitPrice(type) && !(limit > 0) ? 'Enter a limit price'
    : needsLimitPrice(type) && !onTick(limit) ? `Prices go in steps of ${fmtPrice(TICK_SIZE)}`
    : side === 'SELL' && qty > ownedAvailable ? `You can sell up to ${fmtQty(ownedAvailable)} ${symbol}`
    : side === 'BUY' && portfolio && buyReservation(estimate.notional) > portfolio.availableCash ? 'Not enough available cash'
    : null;
  const note = stopNote(side, type, stop, lastPrice);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (problem) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const o = await api.placeOrder(orderRequest({ symbol, side, type, tif, quantity: qty, price: limit, stop }));
      const what = `${side === 'BUY' ? 'Buy' : 'Sell'} order sent: ${fmtQty(o.quantity)} ${symbol}`;
      const how =
        type === 'MARKET' ? ' at market'
        : type === 'LIMIT' ? ` at ${fmtPrice(limit)}${tif !== 'GTC' ? ` (${tif})` : ''}`
        : type === 'STOP' ? `, at market once the price reaches ${fmtPrice(stop)}`
        : `, limit ${fmtPrice(limit)} once the price reaches ${fmtPrice(stop)}`;
      setNotice(what + how);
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

      <div className="grid grid-cols-4 gap-1 rounded-lg bg-slate-950 p-1">
        {ORDER_TYPES.map((t) => (
          <button key={t.value} type="button" onClick={() => setType(t.value)}
            className={`${toggle(type === t.value, 'bg-slate-700 text-white')} px-1 text-xs`}>
            {t.label}
          </button>
        ))}
      </div>
      <p className="text-xs leading-relaxed text-slate-500">{explain(side, type, type === 'LIMIT' ? tif : 'GTC')}</p>

      <label className="flex flex-col gap-1 text-xs text-slate-400">
        Quantity
        <input inputMode="numeric" value={quantity}
          onChange={(e) => setQuantity(e.target.value.replace(/[^0-9]/g, ''))} className={inputCls} />
      </label>

      {needsStopPrice(type) && (
        <label className="flex flex-col gap-1 text-xs text-slate-400">
          Stop price {side === 'BUY' ? '(fires at or above)' : '(fires at or below)'}
          <input inputMode="decimal" value={stopPrice}
            onChange={(e) => setStopPrice(e.target.value.replace(/[^0-9.]/g, ''))} className={inputCls} />
        </label>
      )}

      {needsLimitPrice(type) && (
        <label className="flex flex-col gap-1 text-xs text-slate-400">
          Limit price
          <input inputMode="decimal" value={price}
            onChange={(e) => setPrice(e.target.value.replace(/[^0-9.]/g, ''))} className={inputCls} />
        </label>
      )}

      {type === 'LIMIT' && (
        <label className="flex flex-col gap-1 text-xs text-slate-400">
          Time in force
          <select value={tif} onChange={(e) => setTif(e.target.value as TimeInForce)} className={`${inputCls} font-sans`}>
            {TIME_IN_FORCE.map((t) => (
              <option key={t.value} value={t.value} title={t.hint}>{t.label}</option>
            ))}
          </select>
        </label>
      )}

      <dl className="space-y-1 rounded-lg bg-slate-950/60 px-3 py-2 text-xs">
        <div className="flex justify-between">
          <dt className="text-slate-500">{type === 'LIMIT' ? 'Order' : 'Estimated'} {side === 'BUY' ? 'cost' : 'proceeds'}</dt>
          <dd className="font-mono text-slate-200">{fmtMoney(estimate.notional)}</dd>
        </div>
        <div className="flex justify-between" title="Exchange fee: 0.10% if the order trades straight away (taker), 0.02% if it rests in the book and someone trades against it (maker)">
          <dt className="text-slate-500">Fee {immediate || type === 'STOP' ? '(0.10%)' : '(0.02–0.10%)'}</dt>
          <dd className="font-mono text-slate-200">
            {immediate || type === 'STOP'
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
      {note && <p className="text-xs text-amber-300">{note}</p>}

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
