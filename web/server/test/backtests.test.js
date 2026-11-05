import { test } from 'node:test';
import assert from 'node:assert/strict';
import { STRATEGIES, catalog, resolveParams, runLabel } from '../src/strategies.js';
import { runBuiltInBacktest } from '../src/backtestRunner.js';
import { summary, validateRun, validateUpload } from '../src/backtestValidation.js';

// ---------------------------------------------------------------- strategies

function fakeCtx({ history = [], position = 0, ask = 100, cash = 100_000, openOrders = [], equity = 100_000 } = {}) {
  const orders = [];
  return {
    orders,
    market: () => ({ ask, bid: ask - 0.1 }),
    history: () => history,
    position: () => position,
    availableCash: cash,
    equity,
    openOrders,
    buy: (s, q) => orders.push(['BUY', s, q]),
    sell: (s, q) => orders.push(['SELL', s, q]),
  };
}

test('params: defaults fill in, bounds and cross-field rules apply', () => {
  assert.deepEqual(resolveParams('sma').value, { fast: 12, slow: 48, size: 200 });
  assert.equal(resolveParams('sma', { fast: 50, slow: 20 }).error, 'The fast average must be shorter than the slow one');
  assert.match(resolveParams('sma', { size: 0 }).error, /between 1 and 10000/);
  assert.equal(resolveParams('meanrev', { entryZ: '1.5' }).value.entryZ, 1.5);
  assert.match(resolveParams('nope').error, /Unknown strategy/);
});

test('run labels include the parameters so runs can be told apart', () => {
  assert.equal(runLabel('sma', { fast: 6, slow: 24 }), 'MA crossover 6/24');
  assert.equal(runLabel('meanrev', { window: 150, entryZ: 2 }), 'Mean reversion 150, z 2');
  assert.equal(runLabel('buyhold', {}), 'Buy & hold');
});

test('catalog describes every strategy for the form', () => {
  const keys = catalog().map((s) => s.key);
  assert.deepEqual(keys, ['buyhold', 'sma', 'meanrev']);
  assert.ok(catalog().find((s) => s.key === 'sma').params.some((p) => p.name === 'fast' && p.default === 12));
});

test('buy & hold invests the cash, allowing for the market-buy reservation', () => {
  const ctx = fakeCtx({ ask: 100 });
  STRATEGIES.buyhold.create({}).onTick(ctx, 'AAPL');
  assert.deepEqual(ctx.orders, [['BUY', 'AAPL', Math.floor(98_000 / 110)]]);
});

test('buy & hold tops up after a partial fill, and stops once invested', () => {
  const partlyFilled = fakeCtx({ ask: 100, position: 400, cash: 60_000 }); // only 400 of ~890 filled
  STRATEGIES.buyhold.create({}).onTick(partlyFilled, 'AAPL');
  assert.deepEqual(partlyFilled.orders, [['BUY', 'AAPL', Math.floor(58_800 / 110)]]);

  const invested = fakeCtx({ ask: 100, position: 990, cash: 1_000 });
  STRATEGIES.buyhold.create({}).onTick(invested, 'AAPL');
  assert.equal(invested.orders.length, 0);

  const waiting = fakeCtx({ ask: null });                             // no sellers yet: wait
  STRATEGIES.buyhold.create({}).onTick(waiting, 'AAPL');
  assert.equal(waiting.orders.length, 0);
});

test('sma buys on an uptrend when flat, sells on a downtrend when long', () => {
  const p = { fast: 3, slow: 6, size: 50 };
  const up = fakeCtx({ history: [100, 100, 100, 101, 102, 103] });
  STRATEGIES.sma.create(p).onTick(up, 'AAPL');
  assert.deepEqual(up.orders, [['BUY', 'AAPL', 50]]);

  const down = fakeCtx({ history: [103, 103, 103, 102, 101, 100], position: 50 });
  STRATEGIES.sma.create(p).onTick(down, 'AAPL');
  assert.deepEqual(down.orders, [['SELL', 'AAPL', 50]]);

  const short = fakeCtx({ history: [1, 2] });
  STRATEGIES.sma.create(p).onTick(short, 'AAPL');
  assert.equal(short.orders.length, 0, 'waits for enough history');
});

test('mean reversion buys a deep dip and sells back at the mean', () => {
  const p = { window: 10, entryZ: 2, size: 30 };
  const dip = fakeCtx({ history: [100, 100, 100, 100, 100, 100, 100, 100, 100, 90] });
  STRATEGIES.meanrev.create(p).onTick(dip, 'AAPL');
  assert.deepEqual(dip.orders, [['BUY', 'AAPL', 30]]);

  const recovered = fakeCtx({ history: [99, 99, 99, 99, 99, 99, 99, 99, 99, 101], position: 30 });
  STRATEGIES.meanrev.create(p).onTick(recovered, 'AAPL');
  assert.deepEqual(recovered.orders, [['SELL', 'AAPL', 30]]);
});

test('strategies do nothing while an order is still working', () => {
  const ctx = fakeCtx({ history: Array(200).fill(100).concat([90]), openOrders: [{}] });
  STRATEGIES.meanrev.create({ window: 150, entryZ: 2, size: 1 }).onTick(ctx, 'AAPL');
  STRATEGIES.sma.create({ fast: 2, slow: 5, size: 1 }).onTick(ctx, 'AAPL');
  assert.equal(ctx.orders.length, 0);
});

// ---------------------------------------------------------------- runner

function fakeSim(steps) {
  const calls = { steps: [], removed: null };
  const obs = (i, done, extra = {}) => ({
    tick: i * 20, timeSeconds: i * 5, done,
    markets: { AAPL: { bid: 99.9 + i, ask: 100.1 + i, mid: 100 + i, last: 100 + i } },
    // invested on step 1: little cash left, so buy & hold has nothing more to do
    account: { availableCash: i >= 1 ? 1_000 : 100_000, equity: 100_000, positions: i >= 1 ? { AAPL: { quantity: 5 } } : {} },
    openOrders: [], fills: [], rejected: [], ...extra,
  });
  return {
    calls,
    create: async (body) => {
      calls.create = body;
      return { id: 'bt9', seed: 1234, observation: obs(0, false) };
    },
    step: async (id, body) => {
      calls.steps.push(body);
      const i = calls.steps.length;
      return obs(i, i >= steps, i === 1 ? { fills: [{ side: 'BUY', quantity: 5, symbol: 'AAPL', price: 101 }] } : {});
    },
    result: async () => ({ totalReturnPct: 1.5, equityCurve: [] }),
    remove: async (id) => { calls.removed = id; },
  };
}

test('runner steps at the strategy cadence until done, then returns metrics and cleans up', async () => {
  const sim = fakeSim(3);
  const out = await runBuiltInBacktest({ strategy: 'buyhold', params: {}, symbol: 'AAPL', ticks: 720, seed: 5 }, sim);

  assert.deepEqual(sim.calls.create, { ticks: 720, seed: 5, warmupTicks: 240, startingCash: 100_000 });
  assert.equal(sim.calls.steps.length, 3);
  assert.ok(sim.calls.steps.every((s) => s.advance === STRATEGIES.buyhold.every));
  assert.equal(sim.calls.steps[0].actions[0].op, 'BUY');       // buy & hold buys on the first decision
  assert.equal(sim.calls.steps[1].actions.length, 0);
  assert.equal(out.seed, 1234);
  assert.equal(out.fills, 1);
  assert.equal(out.metrics.totalReturnPct, 1.5);
  assert.match(out.logs[0], /BUY 5 AAPL @ 101/);
  await new Promise((r) => setImmediate(r));
  assert.equal(sim.calls.removed, 'bt9');
});

test('runner cleans up even if a step fails', async () => {
  const sim = fakeSim(3);
  sim.step = async () => { throw new Error('boom'); };
  await assert.rejects(runBuiltInBacktest({ strategy: 'sma', params: { fast: 2, slow: 3, size: 1 }, symbol: 'AAPL', ticks: 60 }, sim));
  await new Promise((r) => setImmediate(r));
  assert.equal(sim.calls.removed, 'bt9');
});

// ---------------------------------------------------------------- validation

test('run request: strategy, market, duration and seed are checked', () => {
  const ok = validateRun({ strategy: 'sma', symbol: 'aapl', durationSeconds: 3600, seed: '42' }, ['AAPL', 'MSFT']);
  assert.deepEqual(ok.value, { strategy: 'sma', symbol: 'AAPL', ticks: 14_400, seed: 42, params: { fast: 12, slow: 48, size: 200 } });
  assert.equal(validateRun({ strategy: 'sma', symbol: 'AAPL', durationSeconds: 3600 }, ['AAPL']).value.seed, null);
  assert.ok(validateRun({ strategy: 'x', symbol: 'AAPL', durationSeconds: 3600 }, ['AAPL']).error);
  assert.ok(validateRun({ strategy: 'sma', symbol: 'GME', durationSeconds: 3600 }, ['AAPL']).error);
  assert.ok(validateRun({ strategy: 'sma', symbol: 'AAPL', durationSeconds: 999999 }, ['AAPL']).error);
  assert.ok(validateRun({ strategy: 'sma', symbol: 'AAPL', durationSeconds: 3600, seed: -3 }, ['AAPL']).error);
});

const goodMetrics = {
  startingCash: 100000, finalEquity: 101000, totalPnl: 1000, totalReturnPct: 1, maxDrawdownPct: 0.5,
  sharpe: null, annualVolatilityPct: null, realizedPnl: 900, unrealizedPnl: 100, fills: 12,
  winningSells: 2, losingSells: 1, winRatePct: 66.67, ticks: 14400, simulatedMinutes: 60,
  buyAndHoldReturnPct: { AAPL: -0.4 }, equityCurve: [{ tick: 0, equity: 100000 }, { tick: 14400, equity: 101000 }],
};

test('upload: keeps known fields only and bounds sizes', () => {
  const { value } = validateUpload({
    name: '  MyStrategy ', seed: 42, logs: ['a', 7, 'b'],
    metrics: { ...goodMetrics, evil: { $where: 'x' } },
  });
  assert.equal(value.name, 'MyStrategy');
  assert.equal(value.metrics.evil, undefined);
  assert.deepEqual(value.logs, ['a', 'b']);
  assert.equal(value.metrics.equityCurve.length, 2);
  assert.equal(value.fills, 12);
});

test('upload: keeps feesPaid; results from before fees have none', () => {
  assert.equal(validateUpload({ name: 'x', metrics: { ...goodMetrics, feesPaid: 12.5 } }).value.metrics.feesPaid, 12.5);
  assert.equal(validateUpload({ name: 'x', metrics: goodMetrics }).value.metrics.feesPaid, null);
  assert.ok(validateUpload({ name: 'x', metrics: { ...goodMetrics, feesPaid: 'some' } }).error);
});

test('upload: rejects bad shapes', () => {
  assert.ok(validateUpload({ name: '', metrics: goodMetrics }).error);
  assert.ok(validateUpload({ name: 'x', metrics: { ...goodMetrics, totalPnl: 'lots' } }).error);
  assert.ok(validateUpload({ name: 'x', metrics: { ...goodMetrics, equityCurve: Array(1001).fill({ tick: 1, equity: 1 }) } }).error);
  assert.ok(validateUpload({ name: 'x', metrics: { ...goodMetrics, equityCurve: [{ tick: 'a' }] } }).error);
  assert.ok(validateUpload({ name: 'x' }).error);
});

test('summary drops the curve for list views', () => {
  const s = summary({ _id: 'abc', name: 'n', source: 'web', seed: 1, ticks: 10, fills: 0, metrics: goodMetrics, createdAt: 'd' });
  assert.equal(s.id, 'abc');
  assert.equal(s.metrics.equityCurve, undefined);
  assert.equal(s.curvePoints, 2);
});
