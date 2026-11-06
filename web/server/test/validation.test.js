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
  assert.deepEqual(value, {
    symbol: 'AAPL', side: 'BUY', type: 'MARKET', quantity: 10, price: null, stopPrice: null, timeInForce: 'GTC',
  });
});

test('order: limit price is required and rounded to cents', () => {
  assert.ok(validateOrder({ symbol: 'AAPL', side: 'SELL', type: 'LIMIT', quantity: 1 }).error);
  const { value } = validateOrder({ symbol: 'AAPL', side: 'SELL', type: 'LIMIT', quantity: 1, price: '190.126' });
  assert.equal(value.price, 190.13);
});

test('order: rejects bad side, type and quantities', () => {
  const base = { symbol: 'AAPL', side: 'BUY', type: 'MARKET', quantity: 1 };
  assert.ok(validateOrder({ ...base, side: 'HOLD' }).error);
  assert.ok(validateOrder({ ...base, type: 'STOP' }).error);          // no stopPrice
  assert.ok(validateOrder({ ...base, type: 'TRAILING' }).error);
  assert.ok(validateOrder({ ...base, quantity: 0 }).error);
  assert.ok(validateOrder({ ...base, quantity: -5 }).error);
  assert.ok(validateOrder({ ...base, quantity: 1.5 }).error);
  assert.ok(validateOrder({ ...base, quantity: 'ten' }).error);
  assert.ok(validateOrder({ ...base, symbol: 'AAPL; DROP' }).error);
});

test('order: stop orders and time in force', () => {
  const base = { symbol: 'AAPL', side: 'SELL', quantity: 5 };
  assert.deepEqual(validateOrder({ ...base, type: 'STOP', stopPrice: '181.004' }).value,
    { ...base, type: 'STOP', quantity: 5, price: null, stopPrice: 181, timeInForce: 'GTC' });
  assert.equal(validateOrder({ ...base, type: 'STOP_LIMIT', stopPrice: 181, price: 180.5 }).value.price, 180.5);
  assert.ok(validateOrder({ ...base, type: 'STOP_LIMIT', stopPrice: 181 }).error);           // needs a limit price
  assert.equal(validateOrder({ ...base, type: 'LIMIT', price: 180, timeInForce: 'IOC' }).value.timeInForce, 'IOC');
  assert.ok(validateOrder({ ...base, type: 'MARKET', timeInForce: 'FOK' }).error);           // limit orders only
  assert.ok(validateOrder({ ...base, type: 'LIMIT', price: 180, timeInForce: 'DAY' }).error);
});

test('news: bounded move, non-zero', () => {
  assert.deepEqual(validateNews({ symbol: 'msft', movePct: 3 }).value, { symbol: 'MSFT', movePct: 3 });
  assert.ok(validateNews({ symbol: 'MSFT', movePct: 0 }).error);
  assert.ok(validateNews({ symbol: 'MSFT', movePct: 50 }).error);
});
