// Validation for backtest requests and SDK uploads. Pure — see test/backtests.test.js.
import { STRATEGIES, resolveParams } from './strategies.js';

export const DURATIONS = { 900: 3_600, 3600: 14_400, 14400: 57_600 }; // seconds -> ticks (250 ms)
const MAX_UPLOAD_CURVE = 1000;
const NUMBER_FIELDS = [
  'startingCash', 'finalEquity', 'totalPnl', 'totalReturnPct', 'maxDrawdownPct', 'sharpe',
  'annualVolatilityPct', 'realizedPnl', 'unrealizedPnl', 'feesPaid', 'fills', 'winningSells', 'losingSells',
  'winRatePct', 'ticks', 'simulatedMinutes',
];

/** Body of POST /api/backtests/run. */
export function validateRun(body, symbols) {
  const strategy = body?.strategy;
  if (!STRATEGIES[strategy]) return { error: 'Choose a strategy' };
  const symbol = typeof body?.symbol === 'string' ? body.symbol.toUpperCase() : '';
  if (!symbols.includes(symbol)) return { error: `Symbol must be one of ${symbols.join(', ')}` };
  const ticks = DURATIONS[Number(body?.durationSeconds)];
  if (!ticks) return { error: 'Duration must be 15 minutes, 1 hour or 4 hours' };
  let seed = null;
  if (body?.seed !== undefined && body?.seed !== null && body?.seed !== '') {
    seed = Number(body.seed);
    if (!Number.isInteger(seed) || seed < 1 || seed > Number.MAX_SAFE_INTEGER) {
      return { error: 'Seed must be a positive whole number (or empty for random)' };
    }
  }
  const p = resolveParams(strategy, body?.params);
  if (p.error) return p;
  return { value: { strategy, symbol, ticks, seed, params: p.value } };
}

/** Body of POST /api/backtests/results (from the Python SDK). Copies only known fields. */
export function validateUpload(body) {
  const name = typeof body?.name === 'string' ? body.name.trim() : '';
  if (!name || name.length > 60) return { error: 'name must be 1-60 characters' };
  const m = body?.metrics;
  if (!m || typeof m !== 'object') return { error: 'metrics missing' };

  const metrics = {};
  for (const f of NUMBER_FIELDS) {
    const v = m[f];
    if (v === null || v === undefined) {
      metrics[f] = null;
    } else if (typeof v === 'number' && Number.isFinite(v)) {
      metrics[f] = v;
    } else {
      return { error: `metrics.${f} must be a number` };
    }
  }
  if (metrics.finalEquity === null || metrics.startingCash === null) return { error: 'metrics incomplete' };

  const curve = Array.isArray(m.equityCurve) ? m.equityCurve : [];
  if (curve.length > MAX_UPLOAD_CURVE) return { error: `equityCurve too long (max ${MAX_UPLOAD_CURVE})` };
  metrics.equityCurve = [];
  for (const p of curve) {
    if (!Number.isFinite(p?.tick) || !Number.isFinite(p?.equity)) return { error: 'equityCurve points need tick and equity' };
    metrics.equityCurve.push({ tick: p.tick, equity: p.equity });
  }
  metrics.buyAndHoldReturnPct = {};
  for (const [s, v] of Object.entries(m.buyAndHoldReturnPct ?? {}).slice(0, 20)) {
    if (/^[A-Z0-9.]{1,12}$/.test(s) && Number.isFinite(v)) metrics.buyAndHoldReturnPct[s] = v;
  }

  const logs = (Array.isArray(body.logs) ? body.logs : [])
    .filter((l) => typeof l === 'string')
    .slice(-50)
    .map((l) => l.slice(0, 300));
  const seed = Number.isSafeInteger(body.seed) ? body.seed : null;

  return {
    value: { name, seed, ticks: metrics.ticks, metrics, logs, fills: metrics.fills ?? 0 },
  };
}

/** Run without its (large) curve, for the list view. */
export function summary(run) {
  const { equityCurve, ...metrics } = run.metrics ?? {};
  return {
    id: String(run._id),
    name: run.name,
    source: run.source,
    strategy: run.strategy ?? null,
    params: run.params ?? null,
    symbol: run.symbol ?? null,
    seed: run.seed,
    ticks: run.ticks,
    fills: run.fills,
    createdAt: run.createdAt,
    metrics,
    curvePoints: equityCurve?.length ?? 0,
  };
}
