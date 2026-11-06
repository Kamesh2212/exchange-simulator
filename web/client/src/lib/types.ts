// Shapes returned by the gateway (web/server) — mirrors the Java services' JSON.

export type Side = 'BUY' | 'SELL';
export type OrderType = 'MARKET' | 'LIMIT' | 'STOP' | 'STOP_LIMIT';
export type TimeInForce = 'GTC' | 'IOC' | 'FOK';
export type OrderStatus =
  | 'PENDING'
  | 'EXECUTING'
  | 'PARTIALLY_FILLED'
  | 'PENDING_CANCEL'
  | 'FILLED'
  | 'CANCELLED'
  | 'FAILED';

export interface User {
  username: string;
  userId: string;
  portfolioId: string;
  startingCash: number;
}

export interface Position {
  id: string;
  symbol: string;
  quantity: number;
  reservedQuantity: number;
  availableQuantity: number;
  averageCost: number;
  currentPrice: number;
  marketValue: number;
  unrealizedPnl: number;
  unrealizedPnlPercent: number;
}

export interface Portfolio {
  cashBalance: number;
  reservedCash: number;
  availableCash: number;
  realizedPnl: number; // after fees
  feesPaid: number;
  totalMarketValue: number;
  totalUnrealizedPnl: number;
  totalPortfolioValue: number;
  startingCash: number;
  totalPnl: number;
  currency: string;
  positions: Position[];
}

export interface Order {
  id: string;
  symbol: string;
  side: Side;
  orderType: OrderType;
  quantity: number;
  price: number | null;
  stopPrice?: number | null;
  timeInForce?: TimeInForce | null;
  filledQuantity: number;
  remainingQuantity: number;
  executedPrice: number | null;
  totalValue: number | null;
  feesPaid: number;
  status: OrderStatus;
  failureReason: string | null;
  createdAt: string;
}

export interface Quote {
  symbol: string;
  price: number;
  open: number;
  high: number;
  low: number;
  volume: number;
  changePercent: number;
}

export interface Level {
  price: number;
  quantity: number;
  orders: number | null;
}

export type TradingPhase = 'OPENING_AUCTION' | 'CONTINUOUS' | 'HALTED';

export interface Book {
  symbol: string;
  bids: Level[];
  asks: Level[];
  phase?: TradingPhase;
  phaseEndsAt?: number | null; // epoch ms when the auction ends
  phaseReason?: string | null; // why it is halted
  indicativePrice?: number | null; // in an auction: the price it would trade at now
  indicativeVolume?: number | null;
}

export interface Trade {
  id: string;
  symbol: string;
  price: number;
  quantity: number;
  side: Side | null; // aggressor
  time: number;
}

export interface Candle {
  time: number; // bucket start, epoch ms
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
}

export interface SimInstrument {
  symbol: string;
  fairValue: number;
  lastTrade: number | null;
  bestBid: number | null;
  bestAsk: number | null;
  spread: number | null;
  trades: number;
  volume: number;
}

export interface NewsEvent {
  at: string;
  symbol: string;
  movePct: number;
  manual: boolean;
}

export interface SimStatus {
  running: boolean;
  connected: boolean;
  tick: number;
  agents: number;
  ordersSent: number;
  fills: number;
  instruments: SimInstrument[];
  news: NewsEvent[];
}

export interface LeaderRow {
  rank: number;
  name: string;
  kind: string;
  pnl: number;
  value: number | null;
  positions: number;
}

// ---------------------------------------------------------------- backtests

export interface StrategyParam {
  name: string;
  label: string;
  default: number;
  min: number;
  max: number;
}

export interface StrategyDef {
  key: string;
  label: string;
  description: string;
  params: StrategyParam[];
}

export interface BacktestMetrics {
  startingCash: number;
  finalEquity: number;
  totalPnl: number;
  totalReturnPct: number;
  maxDrawdownPct: number;
  sharpe: number | null;
  annualVolatilityPct: number | null;
  realizedPnl: number;
  unrealizedPnl: number;
  /** Total exchange fees; missing (null) on runs saved before fees existed. */
  feesPaid?: number | null;
  fills: number;
  winningSells: number;
  losingSells: number;
  winRatePct: number | null;
  buyAndHoldReturnPct: Record<string, number>;
  ticks: number;
  simulatedMinutes: number;
  equityCurve?: { tick: number; equity: number }[];
}

export interface BacktestSummary {
  id: string;
  name: string;
  source: 'web' | 'sdk';
  strategy: string | null;
  params: Record<string, number> | null;
  symbol: string | null;
  seed: number;
  ticks: number;
  fills: number;
  createdAt: string;
  metrics: BacktestMetrics;
}

export interface BacktestDetail extends BacktestSummary {
  logs: string[];
}
