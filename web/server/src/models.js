import mongoose from 'mongoose';

// A UI account. Money and positions live in portfolio-service, keyed by userId.
const userSchema = new mongoose.Schema(
  {
    username: { type: String, required: true },
    usernameKey: { type: String, required: true, unique: true }, // lower-cased, for case-insensitive uniqueness
    passwordHash: { type: String, required: true },
    userId: { type: String, required: true, unique: true },      // UUID used by the Java services
    portfolioId: { type: String, required: true },
    startingCash: { type: Number, required: true },
  },
  { timestamps: true },
);

export const User = mongoose.model('User', userSchema);

// Closed OHLCV candles built from exchange trades, for chart history.
const candleSchema = new mongoose.Schema(
  {
    symbol: { type: String, required: true },
    interval: { type: Number, required: true }, // ms
    time: { type: Number, required: true },     // bucket start, epoch ms
    open: Number,
    high: Number,
    low: Number,
    close: Number,
    volume: Number,
  },
  { versionKey: false },
);
candleSchema.index({ symbol: 1, interval: 1, time: 1 }, { unique: true });

export const Candle = mongoose.model('Candle', candleSchema);

// A finished backtest: run from the web UI (built-in strategy) or uploaded by the Python SDK.
const backtestRunSchema = new mongoose.Schema(
  {
    userId: { type: String, required: true, index: true },
    name: { type: String, required: true },
    source: { type: String, enum: ['web', 'sdk'], required: true },
    strategy: String,                  // built-in key, or null for SDK uploads
    params: mongoose.Schema.Types.Mixed,
    symbol: String,
    seed: Number,
    ticks: Number,
    metrics: mongoose.Schema.Types.Mixed, // as returned by market-simulator, incl. equityCurve
    fills: Number,
    logs: [String],
  },
  { timestamps: true },
);
backtestRunSchema.index({ userId: 1, createdAt: -1 });

export const BacktestRun = mongoose.model('BacktestRun', backtestRunSchema);
