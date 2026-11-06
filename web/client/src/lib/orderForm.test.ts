import { describe, expect, it } from 'vitest';
import { explain, orderRequest, stopNote, typeLabel } from './orderForm';

const base = { symbol: 'AAPL', side: 'SELL' as const, quantity: 5, price: 180, stop: 182, tif: 'GTC' as const };

describe('order requests', () => {
  it('sends only the fields each type uses', () => {
    expect(orderRequest({ ...base, type: 'MARKET' })).toEqual({ symbol: 'AAPL', side: 'SELL', type: 'MARKET', quantity: 5 });
    expect(orderRequest({ ...base, type: 'LIMIT' })).toEqual({ symbol: 'AAPL', side: 'SELL', type: 'LIMIT', quantity: 5, price: 180 });
    expect(orderRequest({ ...base, type: 'STOP' })).toEqual({ symbol: 'AAPL', side: 'SELL', type: 'STOP', quantity: 5, stopPrice: 182 });
    expect(orderRequest({ ...base, type: 'STOP_LIMIT' })).toEqual({
      symbol: 'AAPL', side: 'SELL', type: 'STOP_LIMIT', quantity: 5, price: 180, stopPrice: 182,
    });
  });

  it('time in force goes with limit orders only', () => {
    expect(orderRequest({ ...base, type: 'LIMIT', tif: 'FOK' }).timeInForce).toBe('FOK');
    expect(orderRequest({ ...base, type: 'MARKET', tif: 'FOK' })).not.toHaveProperty('timeInForce');
  });
});

describe('explanations', () => {
  it('describe each type in plain words', () => {
    expect(explain('SELL', 'STOP', 'GTC')).toContain('stop-loss');
    expect(explain('BUY', 'LIMIT', 'FOK')).toContain('or nothing at all');
    expect(explain('BUY', 'LIMIT', 'IOC')).toContain('the rest is cancelled');
  });

  it('warn when a stop would fire straight away', () => {
    expect(stopNote('SELL', 'STOP', 182, 181)).toContain('fire as soon as it arrives');
    expect(stopNote('SELL', 'STOP', 175, 181)).toBeNull();
    expect(stopNote('BUY', 'STOP_LIMIT', 180, 181)).toContain('fire');
    expect(stopNote('BUY', 'LIMIT', 180, 181)).toBeNull();
  });

  it('label orders for tables', () => {
    expect(typeLabel({ orderType: 'STOP', stopPrice: 180 })).toBe('Stop @ 180.00');
    expect(typeLabel({ orderType: 'LIMIT', timeInForce: 'IOC' })).toBe('Limit · IOC');
    expect(typeLabel({ orderType: 'LIMIT', timeInForce: 'GTC' })).toBe('Limit');
  });
});
