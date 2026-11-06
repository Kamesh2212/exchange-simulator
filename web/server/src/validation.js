// Input validation for the gateway's own endpoints. Returns { value } or { error }.

const USERNAME = /^[a-zA-Z0-9_]{3,20}$/;

export function validateCredentials(body) {
  const username = typeof body?.username === 'string' ? body.username.trim() : '';
  const password = typeof body?.password === 'string' ? body.password : '';
  if (!USERNAME.test(username)) {
    return { error: 'Username must be 3-20 characters: letters, digits or underscore' };
  }
  if (password.length < 8 || password.length > 128) {
    return { error: 'Password must be 8-128 characters' };
  }
  return { value: { username, usernameKey: username.toLowerCase(), password } };
}

const ORDER_TYPES = ['MARKET', 'LIMIT', 'STOP', 'STOP_LIMIT'];
const TIME_IN_FORCE = ['GTC', 'IOC', 'FOK'];
const optionalNumber = (v) => (v === undefined || v === null || v === '' ? null : Number(v));
const pennies = (v) => Math.round(v * 100) / 100;

export function validateOrder(body) {
  const symbol = typeof body?.symbol === 'string' ? body.symbol.trim().toUpperCase() : '';
  const side = body?.side;
  const type = body?.type;
  const quantity = Number(body?.quantity);
  const price = optionalNumber(body?.price);
  const stopPrice = optionalNumber(body?.stopPrice);
  const timeInForce = body?.timeInForce ?? 'GTC';
  const hasLimit = type === 'LIMIT' || type === 'STOP_LIMIT';
  const hasStop = type === 'STOP' || type === 'STOP_LIMIT';

  if (!/^[A-Z0-9.]{1,12}$/.test(symbol)) return { error: 'Invalid symbol' };
  if (side !== 'BUY' && side !== 'SELL') return { error: 'Side must be BUY or SELL' };
  if (!ORDER_TYPES.includes(type)) return { error: 'Type must be MARKET, LIMIT, STOP or STOP_LIMIT' };
  if (!Number.isFinite(quantity) || quantity <= 0 || !Number.isInteger(quantity)) {
    return { error: 'Quantity must be a whole number greater than zero' };
  }
  if (quantity > 1_000_000) return { error: 'Quantity too large' };
  if (hasLimit && (!Number.isFinite(price) || price <= 0)) {
    return { error: `${type} orders need a price greater than zero` };
  }
  if (hasStop && (!Number.isFinite(stopPrice) || stopPrice <= 0)) {
    return { error: `${type} orders need a stopPrice greater than zero` };
  }
  if (!TIME_IN_FORCE.includes(timeInForce)) return { error: 'timeInForce must be GTC, IOC or FOK' };
  if (timeInForce !== 'GTC' && type !== 'LIMIT') return { error: `${timeInForce} applies to LIMIT orders only` };
  return {
    value: {
      symbol, side, type, quantity,
      price: hasLimit ? pennies(price) : null,
      stopPrice: hasStop ? pennies(stopPrice) : null,
      timeInForce,
    },
  };
}

export function validateNews(body) {
  const symbol = typeof body?.symbol === 'string' ? body.symbol.trim().toUpperCase() : '';
  const movePct = Number(body?.movePct);
  if (!/^[A-Z0-9.]{1,12}$/.test(symbol)) return { error: 'Invalid symbol' };
  if (!Number.isFinite(movePct) || movePct < -20 || movePct > 20 || movePct === 0) {
    return { error: 'movePct must be between -20 and 20, and not 0' };
  }
  return { value: { symbol, movePct } };
}
