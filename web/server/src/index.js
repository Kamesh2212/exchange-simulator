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

  const app = createApp({ hub, clientDist: config.clientDist });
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

  await startKafka(hub);

  server.listen(config.port, () => console.log(`[web] listening on http://localhost:${config.port}`));

  const shutdown = async () => {
    server.close();
    await mongoose.disconnect().catch(() => {});
    process.exit(0);
  };
  process.on('SIGTERM', shutdown);
  process.on('SIGINT', shutdown);
}

async function startKafka(hub) {
  const kafka = new Kafka({ clientId: 'exchange-web', brokers: config.kafkaBrokers, logLevel: logLevel.WARN });
  // a unique group per process: every gateway instance needs every message
  const consumer = kafka.consumer({ groupId: `exchange-web-${process.pid}-${Date.now()}` });
  await consumer.connect();
  await consumer.subscribe({ topics: ['book.depth', 'trades.executed'], fromBeginning: false });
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
