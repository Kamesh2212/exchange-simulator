import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CandleAggregator, bucketStart } from '../src/candles.js';

test('bucketStart floors to the interval', () => {
  assert.equal(bucketStart(12_345, 5_000), 10_000);
  assert.equal(bucketStart(10_000, 5_000), 10_000);
});

test('trades in one bucket build a single OHLCV candle', () => {
  const agg = new CandleAggregator([5_000]);
  agg.onTrade('AAPL', 100, 10, 10_000);
  agg.onTrade('AAPL', 103, 5, 11_000);
  agg.onTrade('AAPL', 99, 2, 12_000);
  const [u] = agg.onTrade('AAPL', 101, 1, 14_999);

  assert.deepEqual(u.candle, { time: 10_000, open: 100, high: 103, low: 99, close: 101, volume: 18 });
  assert.equal(u.closed, null);
});

test('a trade in a new bucket closes the previous candle', () => {
  const agg = new CandleAggregator([5_000]);
  agg.onTrade('AAPL', 100, 10, 10_000);
  agg.onTrade('AAPL', 102, 10, 11_000);
  const [u] = agg.onTrade('AAPL', 105, 3, 15_000);

  assert.deepEqual(u.closed, { time: 10_000, open: 100, high: 102, low: 100, close: 102, volume: 20 });
  assert.deepEqual(u.candle, { time: 15_000, open: 105, high: 105, low: 105, close: 105, volume: 3 });
});

test('late trades fold into the current candle instead of reopening an old one', () => {
  const agg = new CandleAggregator([5_000]);
  agg.onTrade('AAPL', 100, 1, 15_000);
  const [u] = agg.onTrade('AAPL', 90, 1, 12_000); // arrived out of order

  assert.equal(u.candle.time, 15_000);
  assert.equal(u.candle.low, 90);
  assert.equal(u.closed, null);
});

test('symbols and intervals are independent', () => {
  const agg = new CandleAggregator([5_000, 60_000]);
  const ups = agg.onTrade('AAPL', 100, 1, 10_000);
  agg.onTrade('MSFT', 400, 1, 10_000);

  assert.equal(ups.length, 2);
  assert.equal(agg.currentCandle('AAPL', 60_000).time, 0);
  assert.equal(agg.currentCandle('MSFT', 5_000).open, 400);
  assert.equal(agg.currentCandle('TSLA', 5_000), null);
});

test('returned candles are copies, not live references', () => {
  const agg = new CandleAggregator([5_000]);
  const [u] = agg.onTrade('AAPL', 100, 1, 10_000);
  u.candle.close = -1;
  assert.equal(agg.currentCandle('AAPL', 5_000).close, 100);
});
