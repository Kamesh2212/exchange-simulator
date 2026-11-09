// All settings come from the environment; defaults suit `npm run dev` against the local Docker stack.
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const env = process.env;

export const config = {
  port: Number(env.PORT ?? 3000),
  mongoUrl: env.MONGO_URL ?? 'mongodb://localhost:27017/exchange_web',
  kafkaBrokers: (env.KAFKA_BROKERS ?? 'localhost:9092').split(','),
  // no shared default: without JWT_SECRET each start gets a random secret (sign-ins reset on restart)
  jwtSecret: env.JWT_SECRET?.trim() || crypto.randomBytes(32).toString('hex'),
  cookieSecure: env.COOKIE_SECURE === 'true',
  // how many reverse proxies sit in front of the gateway (0 = none: never trust X-Forwarded-For)
  trustProxyHops: Number(env.TRUST_PROXY_HOPS ?? 0),
  startingCash: Number(env.STARTING_CASH ?? 100000),
  clientDist: env.CLIENT_DIST ?? fileURLToPath(new URL('../../client/dist', import.meta.url)),
  services: {
    orders: env.ORDER_SERVICE_URL ?? 'http://localhost:8084',
    portfolio: env.PORTFOLIO_SERVICE_URL ?? 'http://localhost:8085',
    instruments: env.INSTRUMENT_SERVICE_URL ?? 'http://localhost:8081',
    market: env.MARKET_DATA_SERVICE_URL ?? 'http://localhost:8087',
    simulator: env.SIMULATOR_URL ?? 'http://localhost:8090',
  },
};

if (!env.JWT_SECRET?.trim()) {
  console.warn('[config] JWT_SECRET not set — using a random secret; everyone is signed out when the server restarts');
} else if (env.JWT_SECRET.trim().length < 32) {
  console.warn('[config] JWT_SECRET is short — use at least 32 random characters');
}
