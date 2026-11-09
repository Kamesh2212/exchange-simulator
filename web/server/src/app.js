// Express app wiring (no network listeners here, so it can be tested in isolation).
import fs from 'node:fs';
import path from 'node:path';
import express from 'express';
import cookieParser from 'cookie-parser';
import { authRouter } from './auth.js';
import { apiRouter, listMarkets } from './api.js';
import { backtestsRouter } from './backtests.js';
import { UpstreamError } from './upstream.js';
import { rateLimit } from './rateLimit.js';

export function createApp({ hub, clientDist, backtestSim, trustProxyHops = 0 }) {
  const app = express();
  app.disable('x-powered-by');
  // behind a reverse proxy, req.ip must be the visitor's address or every visitor shares one rate limit
  if (trustProxyHops > 0) app.set('trust proxy', trustProxyHops);
  app.use(express.json({ limit: '32kb' }));
  app.use(cookieParser());

  app.use((req, res, next) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Referrer-Policy', 'same-origin');
    next();
  });

  app.get('/health', (req, res) => res.json({ status: 'UP' }));

  // slow down password guessing
  app.use('/api/auth/login', rateLimit({ windowMs: 60_000, max: 10 }));
  app.use('/api/auth/register', rateLimit({ windowMs: 60_000, max: 5 }));
  app.use('/api/auth', authRouter());
  app.use('/api/backtests/run', rateLimit({ windowMs: 60_000, max: 10 }));
  app.use('/api/backtests', backtestsRouter({ markets: listMarkets, ...(backtestSim ? { sim: backtestSim } : {}) }));
  app.use('/api', apiRouter(hub));
  app.use('/api', (req, res) => res.status(404).json({ message: 'Not found' }));

  // the built React app; any other path falls back to index.html (client-side routing)
  if (clientDist && fs.existsSync(path.join(clientDist, 'index.html'))) {
    app.use(express.static(clientDist, { index: false, maxAge: '1h' }));
    app.get(/^\/(?!api|ws|health).*/, (req, res) => res.sendFile(path.join(clientDist, 'index.html')));
  }

  // errors: upstream status passes through; anything else is a logged 500
  // eslint-disable-next-line no-unused-vars
  app.use((err, req, res, next) => {
    if (err instanceof UpstreamError) return res.status(err.status).json({ message: err.message });
    if (err?.type === 'entity.parse.failed') return res.status(400).json({ message: 'Invalid JSON' });
    console.error('[api] unhandled error', err);
    res.status(500).json({ message: 'Something went wrong' });
  });

  return app;
}
