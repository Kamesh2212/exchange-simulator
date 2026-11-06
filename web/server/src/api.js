// REST endpoints the React app calls. Trading endpoints act on the signed-in user's own
// account only; the user id is taken from the session, never from the request.
import { Router } from 'express';
import { config } from './config.js';
import { Candle, User } from './models.js';
import { INTERVALS } from './candles.js';
import { requireAuth } from './auth.js';
import { upstream, UpstreamError } from './upstream.js';
import { validateNews, validateOrder } from './validation.js';

const wrap = (fn) => (req, res, next) => Promise.resolve(fn(req, res, next)).catch(next);

/** The symbols the live market trades: the simulator's, else every active instrument. */
export async function listMarkets() {
  try {
    const status = await upstream.simulatorStatus();
    return status.instruments.map((i) => i.symbol);
  } catch {
    const page = await upstream.instruments();
    return (page.content ?? []).filter((i) => i.active).map((i) => i.symbol);
  }
}

export function apiRouter(hub) {
  const r = Router();
  const instrumentIds = new Map(); // symbol -> instrument UUID (stable, safe to cache)

  async function instrumentId(symbol) {
    if (!instrumentIds.has(symbol)) {
      const inst = await upstream.instrumentBySymbol(symbol);
      if (!inst?.active) throw new UpstreamError(400, `${symbol} is not tradable`);
      instrumentIds.set(symbol, inst.id);
    }
    return instrumentIds.get(symbol);
  }

  // ------------------------------------------------------------ market (public)

  r.get('/markets', wrap(async (req, res) => res.json(await listMarkets())));

  r.get('/market/:symbol', wrap(async (req, res) => {
    res.json(await upstream.price(req.params.symbol.toUpperCase()));
  }));

  r.get('/market/:symbol/book', (req, res) => {
    res.json(hub.snapshot(req.params.symbol.toUpperCase()));
  });

  r.get('/market/:symbol/candles', wrap(async (req, res) => {
    const symbol = req.params.symbol.toUpperCase();
    const interval = INTERVALS[req.query.interval] ?? INTERVALS['5s'];
    const limit = Math.min(Number(req.query.limit) || 300, 1000);
    const history = await Candle.find({ symbol, interval }, { _id: 0, symbol: 0, interval: 0 })
      .sort({ time: -1 })
      .limit(limit)
      .lean();
    history.reverse();
    const current = hub.currentCandle(symbol, interval);
    if (current && (!history.length || current.time > history[history.length - 1].time)) {
      history.push(current);
    }
    res.json({ symbol, interval, candles: history });
  }));

  // ------------------------------------------------------------ my account

  r.get('/portfolio', requireAuth, wrap(async (req, res) => {
    const p = await upstream.portfolio(req.user.userId);
    res.json({ ...p, startingCash: req.user.startingCash, totalPnl: p.totalPortfolioValue - req.user.startingCash });
  }));

  r.get('/orders', requireAuth, wrap(async (req, res) => {
    const page = await upstream.ordersByUser(req.user.userId);
    res.json(page.content ?? []);
  }));

  r.post('/orders', requireAuth, wrap(async (req, res) => {
    const { value, error } = validateOrder(req.body);
    if (error) return res.status(400).json({ message: error });
    const order = await upstream.placeOrder({
      userId: req.user.userId,
      portfolioId: req.user.portfolioId,
      instrumentId: await instrumentId(value.symbol),
      symbol: value.symbol,
      side: value.side,
      orderType: value.type,
      quantity: value.quantity,
      timeInForce: value.timeInForce,
      ...(value.price !== null ? { price: value.price } : {}),
      ...(value.stopPrice !== null ? { stopPrice: value.stopPrice } : {}),
    });
    res.status(201).json(order);
  }));

  r.delete('/orders/:id', requireAuth, wrap(async (req, res) => {
    if (!/^[0-9a-f-]{36}$/i.test(req.params.id)) return res.status(400).json({ message: 'Invalid order id' });
    const order = await upstream.order(req.params.id);
    if (order.userId !== req.user.userId) return res.status(404).json({ message: 'Order not found' });
    res.json(await upstream.cancelOrder(req.params.id));
  }));

  // ------------------------------------------------------------ simulator

  r.get('/simulator/status', wrap(async (req, res) => res.json(await upstream.simulatorStatus())));

  r.post('/simulator/news', requireAuth, wrap(async (req, res) => {
    const { value, error } = validateNews(req.body);
    if (error) return res.status(400).json({ message: error });
    res.json(await upstream.simulatorNews(value.symbol, value.movePct));
  }));

  // ------------------------------------------------------------ leaderboard

  /** Users (P&L vs starting cash) and simulated traders (P&L since the simulator started). */
  r.get('/leaderboard', wrap(async (req, res) => {
    const users = await User.find({}, { username: 1, userId: 1, startingCash: 1 }).limit(200).lean();
    const userRows = await Promise.all(users.map(async (u) => {
      try {
        const p = await upstream.portfolio(u.userId);
        return {
          name: u.username,
          kind: 'user',
          pnl: round2(p.totalPortfolioValue - u.startingCash),
          value: round2(p.totalPortfolioValue),
          positions: p.positions?.length ?? 0,
        };
      } catch {
        return null;
      }
    }));
    let agentRows = [];
    try {
      agentRows = (await upstream.simulatorAgents()).map((a) => ({
        name: a.id,
        kind: a.type,
        pnl: a.pnl,
        value: null,
        positions: Object.values(a.positions ?? {}).filter((q) => q !== 0).length,
      }));
    } catch {
      /* simulator down: users only */
    }
    const rows = [...userRows.filter(Boolean), ...agentRows].sort((a, b) => b.pnl - a.pnl);
    res.json(rows.map((row, i) => ({ rank: i + 1, ...row })));
  }));

  return r;
}

function round2(v) {
  return Math.round(v * 100) / 100;
}

export { config };
