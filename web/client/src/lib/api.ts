// Thin fetch wrapper for the gateway. Errors carry the server's message for display.
import type {
  BacktestDetail, BacktestSummary, Book, Candle, LeaderRow, Order, Portfolio, Quote, SimStatus, StrategyDef, User,
} from './types';

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function call<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(`/api${path}`, {
    credentials: 'same-origin',
    ...init,
    headers: init.body ? { 'Content-Type': 'application/json', ...init.headers } : init.headers,
  });
  if (res.status === 204) return undefined as T;
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new ApiError(res.status, data.message ?? `Request failed (${res.status})`);
  return data as T;
}

const post = <T>(path: string, body?: unknown) =>
  call<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) });

export const api = {
  me: () => call<User>('/auth/me'),
  login: (username: string, password: string) => post<User>('/auth/login', { username, password }),
  register: (username: string, password: string) => post<User>('/auth/register', { username, password }),
  logout: () => post<void>('/auth/logout'),

  markets: () => call<string[]>('/markets'),
  quote: (symbol: string) => call<Quote>(`/market/${symbol}`),
  book: (symbol: string) => call<{ depth: Book }>(`/market/${symbol}/book`),
  candles: (symbol: string, interval: '5s' | '1m') =>
    call<{ candles: Candle[] }>(`/market/${symbol}/candles?interval=${interval}&limit=500`),

  portfolio: () => call<Portfolio>('/portfolio'),
  orders: () => call<Order[]>('/orders'),
  placeOrder: (o: {
    symbol: string; side: string; type: string; quantity: number;
    price?: number; stopPrice?: number; timeInForce?: string;
  }) =>
    post<Order>('/orders', o),
  cancelOrder: (id: string) => call<Order>(`/orders/${id}`, { method: 'DELETE' }),

  simulator: () => call<SimStatus>('/simulator/status'),
  news: (symbol: string, movePct: number) => post('/simulator/news', { symbol, movePct }),
  leaderboard: () => call<LeaderRow[]>('/leaderboard'),

  strategies: () => call<StrategyDef[]>('/backtests/strategies'),
  backtests: () => call<BacktestSummary[]>('/backtests'),
  backtest: (id: string) => call<BacktestDetail>(`/backtests/${id}`),
  runBacktest: (body: { strategy: string; symbol: string; durationSeconds: number; seed?: number; params: Record<string, number> }) =>
    post<BacktestDetail>('/backtests/run', body),
  deleteBacktest: (id: string) => call<void>(`/backtests/${id}`, { method: 'DELETE' }),
};
