// Drives one backtest on market-simulator with a built-in strategy: create, then
// act-and-advance until done, then fetch the metrics. The simulator client is injected so the
// loop can be tested without a server.
import { STRATEGIES } from './strategies.js';

const HISTORY = 2000;

/**
 * @param {object} opts { strategy, params, symbol, ticks, seed }
 * @param {object} sim  { create(body), step(id, body), result(id), remove(id) }
 * @returns {Promise<{seed:number, metrics:object, fills:number, logs:string[]}>}
 */
export async function runBuiltInBacktest({ strategy, params, symbol, ticks, seed }, sim) {
  const def = STRATEGIES[strategy];
  const impl = def.create(params);
  const created = await sim.create({ ticks, seed, warmupTicks: 240, startingCash: 100_000 });
  const id = created.id;
  const logs = [];
  let fills = 0;
  let obs = created.observation;
  const history = new Map();

  try {
    while (true) {
      // one price per decision, like the SDK's ctx.history
      for (const [s, m] of Object.entries(obs.markets)) {
        const p = m.mid ?? m.last;
        if (p == null) continue;
        const h = history.get(s) ?? [];
        h.push(p);
        if (h.length > HISTORY) h.shift();
        history.set(s, h);
      }

      const actions = [];
      const ctx = {
        market: (s) => obs.markets[s] ?? {},
        history: (s) => history.get(s) ?? [],
        position: (s) => obs.account.positions[s]?.quantity ?? 0,
        availableCash: obs.account.availableCash,
        equity: obs.account.equity,
        openOrders: obs.openOrders,
        buy: (s, quantity) => actions.push({ op: 'BUY', symbol: s, type: 'MARKET', quantity }),
        sell: (s, quantity) => actions.push({ op: 'SELL', symbol: s, type: 'MARKET', quantity }),
      };
      impl.onTick(ctx, symbol);

      obs = await sim.step(id, { actions, advance: def.every });
      fills += obs.fills.length;
      for (const r of obs.rejected) logs.push(`t=${obs.timeSeconds}s rejected: ${r.reason}`);
      for (const f of obs.fills) {
        if (logs.length < 200) logs.push(`t=${obs.timeSeconds}s ${f.side} ${f.quantity} ${f.symbol} @ ${f.price}`);
      }
      if (obs.done) break;
    }
    const metrics = await sim.result(id);
    return { seed: created.seed, metrics, fills, logs };
  } finally {
    sim.remove(id).catch(() => {});
  }
}
