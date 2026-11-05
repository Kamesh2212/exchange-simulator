// /api/backtests — the signed-in user's backtests: run a built-in strategy, upload a result
// from the Python SDK, list, view, delete. Every query is scoped to req.user.userId.
import { Router } from 'express';
import mongoose from 'mongoose';
import { requireAuth } from './auth.js';
import { BacktestRun } from './models.js';
import { runBuiltInBacktest } from './backtestRunner.js';
import { catalog, runLabel } from './strategies.js';
import { upstream } from './upstream.js';
import { summary, validateRun, validateUpload } from './backtestValidation.js';

const wrap = (fn) => (req, res, next) => Promise.resolve(fn(req, res, next)).catch(next);
const MAX_RUNS_PER_USER = 200;

export function backtestsRouter({ sim = upstream.backtest, markets } = {}) {
  const r = Router();
  const running = new Set(); // userIds with a run in progress: one at a time each

  r.get('/strategies', (req, res) => res.json(catalog()));

  r.get('/', requireAuth, wrap(async (req, res) => {
    const runs = await BacktestRun.find({ userId: req.user.userId }).sort({ createdAt: -1 }).limit(MAX_RUNS_PER_USER).lean();
    res.json(runs.map(summary));
  }));

  r.get('/:id', requireAuth, wrap(async (req, res) => {
    if (!mongoose.isValidObjectId(req.params.id)) return res.status(404).json({ message: 'Backtest not found' });
    const run = await BacktestRun.findOne({ _id: req.params.id, userId: req.user.userId }).lean();
    if (!run) return res.status(404).json({ message: 'Backtest not found' });
    res.json({ ...summary(run), metrics: run.metrics, logs: run.logs ?? [] });
  }));

  r.delete('/:id', requireAuth, wrap(async (req, res) => {
    if (!mongoose.isValidObjectId(req.params.id)) return res.status(404).json({ message: 'Backtest not found' });
    const { deletedCount } = await BacktestRun.deleteOne({ _id: req.params.id, userId: req.user.userId });
    if (!deletedCount) return res.status(404).json({ message: 'Backtest not found' });
    res.status(204).end();
  }));

  /** Run a built-in strategy now (one simulated hour takes a few seconds). */
  r.post('/run', requireAuth, wrap(async (req, res) => {
    const symbols = await markets();
    const { value, error } = validateRun(req.body, symbols);
    if (error) return res.status(400).json({ message: error });
    if (running.has(req.user.userId)) {
      return res.status(429).json({ message: 'You already have a backtest running — wait for it to finish' });
    }
    running.add(req.user.userId);
    try {
      const out = await runBuiltInBacktest(value, sim);
      const minutes = Math.round(value.ticks / 240);
      const run = await BacktestRun.create({
        userId: req.user.userId,
        name: `${runLabel(value.strategy, value.params)} · ${value.symbol} · ${minutes >= 60 ? `${minutes / 60}h` : `${minutes}m`}`,
        source: 'web',
        strategy: value.strategy,
        params: value.params,
        symbol: value.symbol,
        seed: out.seed,
        ticks: value.ticks,
        metrics: out.metrics,
        fills: out.fills,
        logs: out.logs.slice(-50),
      });
      res.status(201).json({ ...summary(run.toObject()), metrics: run.metrics, logs: run.logs });
    } finally {
      running.delete(req.user.userId);
    }
  }));

  /** Save a result produced by the Python SDK (`result.upload(...)`). */
  r.post('/results', requireAuth, wrap(async (req, res) => {
    const { value, error } = validateUpload(req.body);
    if (error) return res.status(400).json({ message: error });
    if ((await BacktestRun.countDocuments({ userId: req.user.userId })) >= MAX_RUNS_PER_USER) {
      return res.status(409).json({ message: `You have ${MAX_RUNS_PER_USER} saved backtests — delete some first` });
    }
    const run = await BacktestRun.create({ userId: req.user.userId, source: 'sdk', strategy: null, ...value });
    res.status(201).json(summary(run.toObject()));
  }));

  return r;
}
