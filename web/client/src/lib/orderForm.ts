// Order ticket logic: what each order type does, and the request it sends. Pure — see orderForm.test.ts.
import type { OrderType, Side, TimeInForce } from './types';

export const ORDER_TYPES: { value: OrderType; label: string }[] = [
  { value: 'MARKET', label: 'Market' },
  { value: 'LIMIT', label: 'Limit' },
  { value: 'STOP', label: 'Stop' },
  { value: 'STOP_LIMIT', label: 'Stop limit' },
];

export const TIME_IN_FORCE: { value: TimeInForce; label: string; hint: string }[] = [
  { value: 'GTC', label: 'Good till cancelled', hint: 'Whatever doesn’t trade now waits in the book.' },
  { value: 'IOC', label: 'Immediate or cancel', hint: 'Trades what it can right now; the rest is cancelled.' },
  { value: 'FOK', label: 'Fill or kill', hint: 'Trades all of it right now, or none of it.' },
];

export function needsLimitPrice(type: OrderType): boolean {
  return type === 'LIMIT' || type === 'STOP_LIMIT';
}

export function needsStopPrice(type: OrderType): boolean {
  return type === 'STOP' || type === 'STOP_LIMIT';
}

/** One plain-language sentence on what the order will do. */
export function explain(side: Side, type: OrderType, tif: TimeInForce): string {
  const buy = side === 'BUY';
  switch (type) {
    case 'MARKET':
      return 'Trades immediately at the best prices available now.';
    case 'LIMIT':
      if (tif === 'IOC') return `${buy ? 'Buys' : 'Sells'} what it can right now at your price or better; the rest is cancelled.`;
      if (tif === 'FOK') return `${buy ? 'Buys' : 'Sells'} the whole quantity right now at your price or better, or nothing at all.`;
      return buy
        ? 'Buys only at your price or lower. If nobody sells that low yet, the order waits in the book.'
        : 'Sells only at your price or higher. If nobody buys that high yet, the order waits in the book.';
    case 'STOP':
      return buy
        ? 'Waits, hidden, until the price rises to your stop price, then buys at market (e.g. to catch a breakout).'
        : 'Waits, hidden, until the price falls to your stop price, then sells at market (a stop-loss).';
    case 'STOP_LIMIT':
      return buy
        ? 'Waits until the price rises to your stop price, then places a buy limit order at your limit price.'
        : 'Waits until the price falls to your stop price, then places a sell limit order at your limit price.';
  }
}

/** A stop already past the last trade fires as soon as it arrives — worth saying before it's sent. */
export function stopNote(side: Side, type: OrderType, stop: number, last: number | null): string | null {
  if (!needsStopPrice(type) || !(stop > 0) || last === null) return null;
  const firesNow = side === 'BUY' ? last >= stop : last <= stop;
  return firesNow
    ? `The last trade (${last.toFixed(2)}) is already ${side === 'BUY' ? 'at or above' : 'at or below'} your stop: it will fire as soon as it arrives.`
    : null;
}

/** The body for POST /api/orders. */
export function orderRequest(o: {
  symbol: string;
  side: Side;
  type: OrderType;
  tif: TimeInForce;
  quantity: number;
  price: number;
  stop: number;
}) {
  return {
    symbol: o.symbol,
    side: o.side,
    type: o.type,
    quantity: o.quantity,
    ...(needsLimitPrice(o.type) ? { price: o.price } : {}),
    ...(needsStopPrice(o.type) ? { stopPrice: o.stop } : {}),
    ...(o.type === 'LIMIT' && o.tif !== 'GTC' ? { timeInForce: o.tif } : {}),
  };
}

/** Short label for an order in tables: "Stop 180.00", "Limit · IOC". */
export function typeLabel(o: { orderType: OrderType; stopPrice?: number | null; timeInForce?: TimeInForce | null }): string {
  const base = ORDER_TYPES.find((t) => t.value === o.orderType)?.label ?? o.orderType;
  if (needsStopPrice(o.orderType) && o.stopPrice) return `${base} @ ${o.stopPrice.toFixed(2)}`;
  if (o.orderType === 'LIMIT' && o.timeInForce && o.timeInForce !== 'GTC') return `${base} · ${o.timeInForce}`;
  return base;
}
