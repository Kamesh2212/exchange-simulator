// Calls to the Java services. Errors keep the upstream status and message so the UI can show them.
import { config } from './config.js';

export class UpstreamError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function request(base, path, { method = 'GET', body, timeoutMs = 8000 } = {}) {
  let res;
  try {
    res = await fetch(base + path, {
      method,
      headers: body ? { 'Content-Type': 'application/json' } : undefined,
      body: body ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(timeoutMs),
    });
  } catch (e) {
    throw new UpstreamError(503, `Service unavailable (${new URL(base).host})`);
  }
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = { message: text };
  }
  if (!res.ok) {
    // Java services answer {status, message}; 5xx details stay in their logs
    const message = res.status >= 500 ? 'Upstream service error' : data?.message ?? `Request failed (${res.status})`;
    throw new UpstreamError(res.status, message);
  }
  return data;
}

const s = config.services;

export const upstream = {
  // instruments
  instrumentBySymbol: (symbol) => request(s.instruments, `/api/instruments/symbol/${encodeURIComponent(symbol)}`),
  instruments: () => request(s.instruments, '/api/instruments?size=100'),

  // portfolio
  createPortfolio: (userId) => request(s.portfolio, '/api/portfolio', { method: 'POST', body: { userId } }),
  deposit: (userId, amount) => request(s.portfolio, `/api/portfolio/${userId}/deposit`, { method: 'POST', body: { amount } }),
  portfolio: (userId) => request(s.portfolio, `/api/portfolio/${userId}`),

  // orders
  placeOrder: (order) => request(s.orders, '/api/orders', { method: 'POST', body: order }),
  order: (id) => request(s.orders, `/api/orders/${id}`),
  ordersByUser: (userId, size = 50) =>
    request(s.orders, `/api/orders/user/${userId}?size=${size}&sort=createdAt,desc`),
  cancelOrder: (id) => request(s.orders, `/api/orders/${id}`, { method: 'DELETE' }),

  // market data
  price: (symbol) => request(s.market, `/api/market/price/${encodeURIComponent(symbol)}`),

  // simulator
  simulatorStatus: () => request(s.simulator, '/api/simulator/status', { timeoutMs: 4000 }),
  simulatorAgents: () => request(s.simulator, '/api/simulator/agents', { timeoutMs: 4000 }),
  // backtests (long-running steps: generous timeouts)
  backtest: {
    create: (body) => request(s.simulator, '/api/backtests', { method: 'POST', body, timeoutMs: 30_000 }),
    step: (id, body) => request(s.simulator, `/api/backtests/${id}/step`, { method: 'POST', body, timeoutMs: 30_000 }),
    result: (id) => request(s.simulator, `/api/backtests/${id}/result`, { timeoutMs: 30_000 }),
    remove: (id) => request(s.simulator, `/api/backtests/${id}`, { method: 'DELETE' }),
  },
  simulatorNews: (symbol, movePct) =>
    request(s.simulator, '/api/simulator/news', { method: 'POST', body: { symbol, movePct } }),
};
