// Starts the gateway: MongoDB, Kafka consumer, HTTP + WebSocket server.
import http from 'node:http';
import mongoose from 'mongoose';
import { Kafka, logLevel } from 'kafkajs';
import { WebSocketServer } from 'ws';
import { config } from './config.js';
import { createApp } from './app.js';
import { MarketHub } from './marketHub.js';
import { Candle } from './models.js';

async function main() {
  await mongoose.connect(config.mongoUrl);
  console.log('[web] MongoDB connected');

  const hub = new MarketHub({
    persistCandle: (c) =>
      Candle.updateOne({ symbol: c.symbol, interval: c.interval, time: c.time }, { $set: c }, { upsert: true }),
  });

  const app = createApp({ hub, clientDist: config.clientDist, trustProxyHops: config.trustProxyHops });
  const server = http.createServer(app);

  // live market data: one socket per browser tab, subscriptions per symbol
  const wss = new WebSocketServer({ server, path: '/ws', maxPayload: 4096 });
  wss.on('connection', (socket) => {
    const client = { send: (json) => socket.readyState === socket.OPEN && socket.send(json) };
    hub.addClient(client);
    socket.on('message', (data) => hub.onClientMessage(client, data.toString()));
    socket.on('close', () => hub.removeClient(client));
    socket.on('error', () => hub.removeClient(client));
  });

  // serve HTTP first: the app works (accounts, orders, backtests) even before live data flows
  server.listen(config.port, () => console.log(`[web] listening on http://localhost:${config.port}`));
  startKafka(hub);

  const shutdown = async () => {
    server.close();
    await mongoose.disconnect().catch(() => {});
    process.exit(0);
  };
  process.on('SIGTERM', shutdown);
  process.on('SIGINT', shutdown);
}

export const MARKET_TOPICS = ['book.depth', 'trades.executed'];

/** Connects to Kafka and streams market data into the hub; retries until it succeeds. */
async function startKafka(hub, attempt = 1) {
  try {
    await consumeMarketData(hub);
  } catch (e) {
    const delay = Math.min(30_000, 2_000 * attempt);
    console.warn(`[kafka] not ready (${e.message}); retrying in ${delay / 1000}s`);
    setTimeout(() => startKafka(hub, attempt + 1), delay);
  }
}

async function consumeMarketData(hub) {
  const kafka = new Kafka({ clientId: 'exchange-web', brokers: config.kafkaBrokers, logLevel: logLevel.WARN });

  // On a brand-new Kafka these topics don't exist until the exchange first publishes, and
  // subscribing to a missing topic fails — so make sure they exist (no-op if they do).
  const admin = kafka.admin();
  await admin.connect();
  try {
    const existing = new Set(await admin.listTopics());
    const missing = MARKET_TOPICS.filter((t) => !existing.has(t));
    if (missing.length) {
      await admin.createTopics({ topics: missing.map((topic) => ({ topic, numPartitions: 1 })), waitForLeaders: true });
      console.log('[kafka] created topics', missing.join(', '));
    }
  } finally {
    await admin.disconnect();
  }

  // a unique group per process: every gateway instance needs every message
  const consumer = kafka.consumer({ groupId: `exchange-web-${process.pid}-${Date.now()}` });
  await consumer.connect();
  await consumer.subscribe({ topics: MARKET_TOPICS, fromBeginning: false });
  await consumer.run({
    eachMessage: async ({ topic, message }) => {
      try {
        const event = JSON.parse(message.value.toString());
        if (topic === 'book.depth') hub.onDepth(event);
        else hub.onTrade(event);
      } catch (e) {
        console.warn('[kafka] bad message on', topic, e.message);
      }
    },
  });
  console.log('[web] consuming book.depth and trades.executed');
}

main().catch((e) => {
  console.error('[web] failed to start', e);
  process.exit(1);
});
