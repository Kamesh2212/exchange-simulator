import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createApp } from '../src/app.js';

async function withServer(options, run) {
  const server = http.createServer(createApp({ hub: {}, ...options }));
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  try {
    await run(`http://127.0.0.1:${server.address().port}`);
  } finally {
    server.close();
  }
}

// invalid credentials are refused with 400 before touching the database; the limiter answers 429
const register = (base, forwardedFor) => fetch(`${base}/api/auth/register`, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': forwardedFor },
  body: JSON.stringify({ username: 'x', password: 'y' }),
}).then((r) => r.status);

async function exhaust(base, ip) {
  for (let i = 0; i < 5; i++) assert.equal(await register(base, ip), 400);
  assert.equal(await register(base, ip), 429);
}

test('behind one proxy, each visitor has their own rate limit', async () => {
  await withServer({ trustProxyHops: 1 }, async (base) => {
    await exhaust(base, '203.0.113.1');
    assert.equal(await register(base, '203.0.113.2'), 400);
  });
});

test('a visitor cannot dodge the limit by forging X-Forwarded-For through the proxy', async () => {
  await withServer({ trustProxyHops: 1 }, async (base) => {
    // the proxy appends the real address last; the forged part in front is ignored
    await exhaust(base, '1.1.1.1, 203.0.113.9');
    assert.equal(await register(base, '2.2.2.2, 203.0.113.9'), 429);
  });
});

test('with no proxy configured, X-Forwarded-For is not trusted', async () => {
  await withServer({}, async (base) => {
    await exhaust(base, '203.0.113.1');
    assert.equal(await register(base, '203.0.113.2'), 429);
  });
});
