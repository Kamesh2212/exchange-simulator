import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateCredentials, validateNews, validateOrder } from '../src/validation.js';

test('credentials: valid input is normalised', () => {
  const { value } = validateCredentials({ username: ' Trader_1 ', password: 'longenough' });
  assert.equal(value.username, 'Trader_1');
  assert.equal(value.usernameKey, 'trader_1');
});

test('credentials: bad usernames and short passwords are rejected', () => {
  assert.ok(validateCredentials({ username: 'ab', password: 'longenough' }).error);
  assert.ok(validateCredentials({ username: 'has space', password: 'longenough' }).error);
  assert.ok(validateCredentials({ username: 'x'.repeat(21), password: 'longenough' }).error);
  assert.ok(validateCredentials({ username: 'trader', password: 'short' }).error);
  assert.ok(validateCredentials({ username: { $ne: '' }, password: 'longenough' }).error); // no injection objects
  assert.ok(validateCredentials(undefined).error);
});

test('order: market order needs no price, symbol is upper-cased', () => {
  const { value } = validateOrder({ symbol: 'aapl', side: 'BUY', type: 'MARKET', quantity: '10' });
  assert.deepEqual(value, { symbol: 'AAPL', side: 'BUY', type: 'MARKET', quantity: 10, price: null });
});

test('order: limit price is required and rounded to cents', () => {
  assert.ok(validateOrder({ symbol: 'AAPL', side: 'SELL', type: 'LIMIT', quantity: 1 }).error);
  const { value } = validateOrder({ symbol: 'AAPL', side: 'SELL', type: 'LIMIT', quantity: 1, price: '190.126' });
  assert.equal(value.price, 190.13);
});

test('order: rejects bad side, type and quantities', () => {
  const base = { symbol: 'AAPL', side: 'BUY', type: 'MARKET', quantity: 1 };
  assert.ok(validateOrder({ ...base, side: 'HOLD' }).error);
  assert.ok(validateOrder({ ...base, type: 'STOP' }).error);
  assert.ok(validateOrder({ ...base, quantity: 0 }).error);
  assert.ok(validateOrder({ ...base, quantity: -5 }).error);
  assert.ok(validateOrder({ ...base, quantity: 1.5 }).error);
  assert.ok(validateOrder({ ...base, quantity: 'ten' }).error);
  assert.ok(validateOrder({ ...base, symbol: 'AAPL; DROP' }).error);
});

test('news: bounded move, non-zero', () => {
  assert.deepEqual(validateNews({ symbol: 'msft', movePct: 3 }).value, { symbol: 'MSFT', movePct: 3 });
  assert.ok(validateNews({ symbol: 'MSFT', movePct: 0 }).error);
  assert.ok(validateNews({ symbol: 'MSFT', movePct: 50 }).error);
});
