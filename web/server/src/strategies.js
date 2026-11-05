// Built-in strategies that can be backtested from the browser (the same ideas as the Python
// SDK examples). Each takes a small Context and places orders through it. Pure logic — see
// test/strategies.test.js.

const mean = (xs) => xs.reduce((a, b) => a + b, 0) / xs.length;
const stdev = (xs) => {
  const m = mean(xs);
  return Math.sqrt(xs.reduce((a, b) => a + (b - m) ** 2, 0) / xs.length);
};

export const STRATEGIES = {
  buyhold: {
    label: 'Buy & hold',
    description: 'Invest the cash at the start and hold. The baseline to beat.',
    every: 20,
    params: {},
    create: () => ({
      // Keeps buying until (nearly) fully invested: a large market order often only partly
      // fills against the visible book, and the unfilled rest is cancelled.
      onTick(ctx, symbol) {
        const m = ctx.market(symbol);
        if (ctx.openOrders.length || !m.ask) return;
        // market buys reserve price + 10%, plus the 0.10% taker fee
        const qty = Math.floor((ctx.availableCash * 0.98) / (m.ask * 1.1 * 1.001));
        if (qty * m.ask >= ctx.equity * 0.02) ctx.buy(symbol, qty);     // stop once ~all invested
      },
    }),
  },

  sma: {
    label: 'Moving-average crossover',
    description: 'Trend following: hold while the fast average is above the slow one, otherwise stay in cash.',
    every: 20,
    params: {
      fast: { label: 'Fast average (decisions)', default: 12, min: 2, max: 200 },
      slow: { label: 'Slow average (decisions)', default: 48, min: 3, max: 1000 },
      size: { label: 'Shares per trade', default: 200, min: 1, max: 10_000 },
    },
    validate: (p) => (p.fast >= p.slow ? 'The fast average must be shorter than the slow one' : null),
    create: (p) => ({
      onTick(ctx, symbol) {
        const prices = ctx.history(symbol);
        if (prices.length < p.slow || ctx.openOrders.length) return;
        const fast = mean(prices.slice(-p.fast));
        const slow = mean(prices.slice(-p.slow));
        const held = ctx.position(symbol);
        if (fast > slow * 1.0005 && held === 0) ctx.buy(symbol, p.size);
        else if (fast < slow * 0.9995 && held > 0) ctx.sell(symbol, held);
      },
    }),
  },

  meanrev: {
    label: 'Mean reversion',
    description: 'Buy when the price is unusually far below its recent average; sell once it gets back to it.',
    every: 8,
    params: {
      window: { label: 'Average over (decisions)', default: 150, min: 10, max: 2000 },
      entryZ: { label: 'Buy at standard deviations below', default: 2, min: 0.5, max: 5 },
      size: { label: 'Shares per trade', default: 200, min: 1, max: 10_000 },
    },
    create: (p) => ({
      onTick(ctx, symbol) {
        const prices = ctx.history(symbol).slice(-p.window);
        if (prices.length < p.window || ctx.openOrders.length) return;
        const sd = stdev(prices);
        if (sd === 0) return;
        const z = (prices[prices.length - 1] - mean(prices)) / sd;
        const held = ctx.position(symbol);
        if (held === 0 && z < -p.entryZ) ctx.buy(symbol, p.size);
        else if (held > 0 && z > 0) ctx.sell(symbol, held);
      },
    }),
  },
};

/** Fills in defaults and checks bounds. Returns { value } or { error }. */
export function resolveParams(strategyKey, raw = {}) {
  const def = STRATEGIES[strategyKey];
  if (!def) return { error: `Unknown strategy "${strategyKey}"` };
  const value = {};
  for (const [name, spec] of Object.entries(def.params)) {
    const v = raw[name] === undefined || raw[name] === '' ? spec.default : Number(raw[name]);
    if (!Number.isFinite(v) || v < spec.min || v > spec.max) {
      return { error: `${spec.label} must be between ${spec.min} and ${spec.max}` };
    }
    value[name] = name === 'entryZ' ? v : Math.round(v);
  }
  const problem = def.validate?.(value);
  return problem ? { error: problem } : { value };
}

/** Short name that tells runs apart, e.g. "MA crossover 6/24" or "Mean reversion 150, z 2". */
export function runLabel(strategyKey, p) {
  switch (strategyKey) {
    case 'sma': return `MA crossover ${p.fast}/${p.slow}`;
    case 'meanrev': return `Mean reversion ${p.window}, z ${p.entryZ}`;
    case 'buyhold': return 'Buy & hold';
    default: return STRATEGIES[strategyKey]?.label ?? strategyKey;
  }
}

/** Public description for the UI's form. */
export function catalog() {
  return Object.entries(STRATEGIES).map(([key, s]) => ({
    key,
    label: s.label,
    description: s.description,
    params: Object.entries(s.params).map(([name, p]) => ({ name, ...p })),
  }));
}
