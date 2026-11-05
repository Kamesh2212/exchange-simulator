// Builds OHLCV candles from a stream of trades. Pure logic, no I/O — see test/candles.test.js.

export const INTERVALS = {
  '5s': 5_000,
  '1m': 60_000,
};

/** Start of the bucket that `ts` falls into. */
export function bucketStart(ts, intervalMs) {
  return Math.floor(ts / intervalMs) * intervalMs;
}

export class CandleAggregator {
  constructor(intervals = Object.values(INTERVALS)) {
    this.intervals = intervals;
    /** key `${symbol}|${interval}` -> current (open) candle */
    this.current = new Map();
  }

  /**
   * Adds a trade. Returns, per interval, the updated current candle and — when the trade
   * opened a new bucket — the candle that just closed (so it can be persisted).
   * Trades older than the current bucket (late arrivals) are folded into the current one.
   */
  onTrade(symbol, price, quantity, ts) {
    const updates = [];
    for (const interval of this.intervals) {
      const key = `${symbol}|${interval}`;
      const time = bucketStart(ts, interval);
      const cur = this.current.get(key);
      let closed = null;
      let candle;

      if (!cur || time > cur.time) {
        if (cur) closed = cur;
        candle = { time, open: price, high: price, low: price, close: price, volume: quantity };
        this.current.set(key, candle);
      } else {
        candle = cur;
        candle.high = Math.max(candle.high, price);
        candle.low = Math.min(candle.low, price);
        candle.close = price;
        candle.volume += quantity;
      }
      updates.push({ symbol, interval, candle: { ...candle }, closed: closed ? { ...closed } : null });
    }
    return updates;
  }

  currentCandle(symbol, interval) {
    const c = this.current.get(`${symbol}|${interval}`);
    return c ? { ...c } : null;
  }
}
