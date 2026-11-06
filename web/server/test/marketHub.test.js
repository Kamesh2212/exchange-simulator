import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MarketHub } from '../src/marketHub.js';
import { rateLimit } from '../src/rateLimit.js';

function fakeClient() {
  const sent = [];
  return { sent, send: (json) => sent.push(JSON.parse(json)) };
}

const depth = (symbol, bid, ask) => ({
  instrumentId: symbol,
  sequence: 1,
  timestamp: 1,
  bids: [{ price: bid, quantity: '50', orders: 2 }],
  asks: [{ price: ask, quantity: '40', orders: 1 }],
});

const trade = (symbol, price, qty, time, side = 'BUY') => ({
  tradeId: `t-${time}`,
  instrumentId: symbol,
  executionPrice: price,
  quantity: qty,
  aggressorSide: side,
  executedAt: time,
});

test('subscribing sends a snapshot of book and recent trades', () => {
  const hub = new MarketHub();
  hub.onDepth(depth('AAPL', 99.9, 100.1));
  hub.onTrade(trade('AAPL', 100, 5, 1_000));
  const c = fakeClient();
  hub.addClient(c);

  hub.onClientMessage(c, JSON.stringify({ op: 'subscribe', symbols: ['AAPL'] }));

  assert.equal(c.sent.length, 1);
  assert.equal(c.sent[0].type, 'snapshot');
  assert.equal(c.sent[0].depth.bids[0].price, 99.9);
  assert.equal(c.sent[0].depth.bids[0].quantity, 50); // numeric, not string
  assert.equal(c.sent[0].trades[0].price, 100);
});

test('depth carries the trading phase and the auction indicative price', () => {
  const hub = new MarketHub();
  hub.onDepth({ ...depth('AAPL', 101, 99), phase: 'OPENING_AUCTION', phaseEndsAt: 5000, indicativePrice: '100.00', indicativeVolume: '40' });
  const auction = hub.snapshot('AAPL').depth;
  assert.equal(auction.phase, 'OPENING_AUCTION');
  assert.equal(auction.phaseEndsAt, 5000);
  assert.equal(auction.indicativePrice, 100);
  assert.equal(auction.indicativeVolume, 40);

  hub.onDepth(depth('AAPL', 99.9, 100.1)); // an exchange that sends no phase is trading normally
  assert.equal(hub.snapshot('AAPL').depth.phase, 'CONTINUOUS');
  assert.equal(hub.snapshot('MSFT').depth.phase, 'CONTINUOUS');
});

test('updates only reach clients subscribed to that symbol', () => {
  const hub = new MarketHub();
  const aapl = fakeClient();
  const msft = fakeClient();
  hub.addClient(aapl);
  hub.addClient(msft);
  hub.onClientMessage(aapl, JSON.stringify({ op: 'subscribe', symbols: ['AAPL'] }));
  hub.onClientMessage(msft, JSON.stringify({ op: 'subscribe', symbols: ['MSFT'] }));
  aapl.sent.length = 0;
  msft.sent.length = 0;

  hub.onTrade(trade('AAPL', 100, 5, 1_000));

  assert.deepEqual(aapl.sent.map((m) => m.type), ['trade', 'candle', 'candle']); // trade + 5s and 1m candles
  assert.equal(msft.sent.length, 0);
});

test('closed candles are persisted, the open one is not', async () => {
  const stored = [];
  const hub = new MarketHub({ persistCandle: async (c) => stored.push(c) });
  hub.onTrade(trade('AAPL', 100, 1, 10_000));
  hub.onTrade(trade('AAPL', 101, 1, 12_000));
  assert.equal(stored.length, 0);

  hub.onTrade(trade('AAPL', 102, 1, 15_000)); // new 5s bucket
  await new Promise((r) => setImmediate(r));

  assert.equal(stored.length, 1);
  assert.deepEqual(stored[0], { symbol: 'AAPL', interval: 5_000, time: 10_000, open: 100, high: 101, low: 100, close: 101, volume: 2 });
});

test('trade tape keeps the newest trades first and is bounded', () => {
  const hub = new MarketHub();
  for (let i = 0; i < 100; i++) hub.onTrade(trade('AAPL', 100 + i, 1, 1_000 + i));
  const { trades } = hub.snapshot('AAPL');
  assert.equal(trades.length, 60);
  assert.equal(trades[0].price, 199);
});

test('garbage and unknown messages from clients are ignored', () => {
  const hub = new MarketHub();
  const c = fakeClient();
  hub.addClient(c);
  hub.onClientMessage(c, 'not json');
  hub.onClientMessage(c, JSON.stringify({ op: 'subscribe', symbols: ['<script>', 42, 'OK'] }));
  assert.deepEqual([...c.symbols], ['OK']);
});

test('rate limiter blocks after the limit within a window', () => {
  const limit = rateLimit({ windowMs: 60_000, max: 2 });
  const results = [];
  for (let i = 0; i < 3; i++) {
    const res = {
      headers: {},
      setHeader(k, v) { this.headers[k] = v; },
      status(code) { results.push(code); return this; },
      json() { return this; },
    };
    limit({ ip: '1.2.3.4' }, res, () => results.push('next'));
  }
  assert.deepEqual(results, ['next', 'next', 429]);
});
