// Live market state fed by Kafka, pushed to browsers over WebSocket.
//
//   Kafka book.depth / trades.executed ──▶ MarketHub ──▶ WebSocket clients (subscribed per symbol)
//                                              └──▶ closed candles ──▶ MongoDB (chart history)
import { CandleAggregator } from './candles.js';

const MAX_TRADES = 60;

export class MarketHub {
  /**
   * @param {object} opts
   * @param {(candle: object) => Promise<void>} [opts.persistCandle] stores a closed candle
   */
  constructor({ persistCandle } = {}) {
    this.depth = new Map();      // symbol -> latest snapshot
    this.trades = new Map();     // symbol -> recent trades, newest first
    this.candles = new CandleAggregator();
    this.persistCandle = persistCandle ?? (async () => {});
    this.clients = new Set();    // { send(json), symbols: Set }
  }

  // ---------------------------------------------------------------- inputs

  onDepth(event) {
    const snapshot = {
      symbol: event.instrumentId,
      bids: (event.bids ?? []).map(levelOut),
      asks: (event.asks ?? []).map(levelOut),
      sequence: event.sequence,
      timestamp: event.timestamp,
      // trading phase: OPENING_AUCTION | CONTINUOUS | HALTED (older exchanges send none)
      phase: event.phase ?? 'CONTINUOUS',
      phaseEndsAt: event.phaseEndsAt || null,
      phaseReason: event.phaseReason ?? null,
      indicativePrice: event.indicativePrice == null ? null : Number(event.indicativePrice),
      indicativeVolume: event.indicativeVolume == null ? null : Number(event.indicativeVolume),
    };
    this.depth.set(snapshot.symbol, snapshot);
    this.broadcast(snapshot.symbol, { type: 'depth', ...snapshot });
  }

  onTrade(event) {
    const symbol = event.instrumentId;
    const trade = {
      id: event.tradeId,
      symbol,
      price: Number(event.executionPrice),
      quantity: Number(event.quantity),
      side: event.aggressorSide ?? null, // who crossed the spread
      time: Number(event.executedAt) || Date.now(),
    };
    const list = this.trades.get(symbol) ?? [];
    list.unshift(trade);
    if (list.length > MAX_TRADES) list.length = MAX_TRADES;
    this.trades.set(symbol, list);
    this.broadcast(symbol, { type: 'trade', trade });

    for (const u of this.candles.onTrade(symbol, trade.price, trade.quantity, trade.time)) {
      this.broadcast(symbol, { type: 'candle', symbol, interval: u.interval, candle: u.candle });
      if (u.closed) {
        this.persistCandle({ symbol, interval: u.interval, ...u.closed }).catch((e) =>
          console.error('[hub] failed to store candle', e.message),
        );
      }
    }
  }

  // ---------------------------------------------------------------- queries

  snapshot(symbol) {
    return {
      type: 'snapshot',
      symbol,
      depth: this.depth.get(symbol) ?? { symbol, bids: [], asks: [], phase: 'CONTINUOUS' },
      trades: this.trades.get(symbol) ?? [],
    };
  }

  currentCandle(symbol, interval) {
    return this.candles.currentCandle(symbol, interval);
  }

  // ---------------------------------------------------------------- websocket clients

  addClient(client) {
    client.symbols = new Set();
    this.clients.add(client);
  }

  removeClient(client) {
    this.clients.delete(client);
  }

  /** Client message: {"op":"subscribe","symbols":["AAPL"]} or {"op":"unsubscribe",...} */
  onClientMessage(client, raw) {
    let msg;
    try {
      msg = JSON.parse(raw);
    } catch {
      return;
    }
    const symbols = Array.isArray(msg?.symbols)
      ? msg.symbols.filter((s) => typeof s === 'string' && /^[A-Z0-9.]{1,12}$/.test(s)).slice(0, 20)
      : [];
    if (msg?.op === 'subscribe') {
      for (const s of symbols) {
        client.symbols.add(s);
        client.send(JSON.stringify(this.snapshot(s)));
      }
    } else if (msg?.op === 'unsubscribe') {
      symbols.forEach((s) => client.symbols.delete(s));
    }
  }

  broadcast(symbol, message) {
    const json = JSON.stringify(message);
    for (const c of this.clients) {
      if (c.symbols.has(symbol)) {
        try {
          c.send(json);
        } catch {
          /* dropped connection; removed on close */
        }
      }
    }
  }
}

function levelOut(l) {
  return { price: Number(l.price), quantity: Number(l.quantity), orders: l.orders ?? null };
}
