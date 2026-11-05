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
