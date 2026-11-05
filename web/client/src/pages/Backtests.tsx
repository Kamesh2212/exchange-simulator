import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { api } from '../lib/api';
import { DURATIONS, MAX_COMPARE, SERIES_COLORS, durationLabel, versusBuyAndHold } from '../lib/backtests';
import { fmtMoney, fmtPct, fmtQty, tone } from '../lib/format';
import { isPreFees } from '../lib/rules';
import { usePoll } from '../lib/hooks';
import type { BacktestDetail, BacktestSummary, StrategyDef } from '../lib/types';
import { EquityChart, type EquityLine } from '../components/EquityChart';
import { Empty, ErrorNote, Panel } from '../components/ui';

interface FormState {
  strategy: string;
  symbol: string;
  durationSeconds: number;
  seed: string;
  params: Record<string, string>;
}

export function Backtests() {
  const [strategies, setStrategies] = useState<StrategyDef[]>([]);
  const { data: markets } = usePoll(api.markets, 60_000);
  const [runs, setRuns] = useState<BacktestSummary[] | null>(null);
  const [details, setDetails] = useState<Record<string, BacktestDetail>>({});
  const [selected, setSelected] = useState<string[]>([]);
  const [form, setForm] = useState<FormState>({ strategy: 'sma', symbol: 'AAPL', durationSeconds: 3600, seed: '', params: {} });
  const [running, setRunning] = useState<number | null>(null); // seconds elapsed while running
  const [error, setError] = useState<string | null>(null);

  const strategy = strategies.find((s) => s.key === form.strategy);

  const loadRuns = () => api.backtests().then((list) => {
    setRuns(list);
    return list;
  });

  useEffect(() => {
    api.strategies().then(setStrategies).catch((e) => setError(e.message));
    loadRuns().then((list) => setSelected(list.slice(0, 1).map((r) => r.id))).catch((e) => setError(e.message));
  }, []);

  // fetch curves for selected runs we haven't loaded yet
  useEffect(() => {
    for (const id of selected) {
      if (!details[id]) {
        api.backtest(id).then((d) => setDetails((prev) => ({ ...prev, [id]: d }))).catch(() => {});
      }
    }
  }, [selected, details]);

  // tick a visible timer while a run is in progress
  useEffect(() => {
    if (running === null) return;
    const t = setInterval(() => setRunning((s) => (s === null ? null : s + 1)), 1000);
    return () => clearInterval(t);
  }, [running === null]); // eslint-disable-line react-hooks/exhaustive-deps

  const lines: EquityLine[] = useMemo(
    () => selected
      .map((id, i) => (details[id] ? { id, color: SERIES_COLORS[i % SERIES_COLORS.length], metrics: details[id].metrics } : null))
      .filter((l): l is EquityLine => l !== null),
    [selected, details],
  );

  function toggle(id: string) {
    setSelected((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id].slice(-MAX_COMPARE)));
  }

  async function run(e: FormEvent) {
    e.preventDefault();
    if (!strategy) return;
    setError(null);
    setRunning(0);
    try {
      const params: Record<string, number> = {};
      for (const p of strategy.params) params[p.name] = Number(form.params[p.name] ?? p.default);
      const result = await api.runBacktest({
        strategy: form.strategy,
        symbol: form.symbol,
        durationSeconds: form.durationSeconds,
        params,
        ...(form.seed.trim() ? { seed: Number(form.seed) } : {}),
      });
      setDetails((prev) => ({ ...prev, [result.id]: result }));
      await loadRuns();
      setSelected((prev) => [result.id, ...prev.filter((x) => x !== result.id)].slice(0, MAX_COMPARE));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Backtest failed');
    } finally {
      setRunning(null);
    }
  }

  /** Put a previous run's settings back in the form — same seed = same market. */
  function rerun(r: BacktestSummary) {
    if (r.source !== 'web' || !r.strategy) return;
    setForm({
      strategy: r.strategy,
      symbol: r.symbol ?? 'AAPL',
      durationSeconds: Math.round(r.ticks / 4),
      seed: String(r.seed),
      params: Object.fromEntries(Object.entries(r.params ?? {}).map(([k, v]) => [k, String(v)])),
    });
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  async function remove(id: string) {
    await api.deleteBacktest(id).catch((e) => setError(e.message));
    setSelected((prev) => prev.filter((x) => x !== id));
    loadRuns().catch(() => {});
  }

  const selectedRuns = selected.map((id) => runs?.find((r) => r.id === id)).filter((r): r is BacktestSummary => !!r);

  return (
    <div className="flex flex-col gap-4">
      <div>
        <h1 className="text-xl font-semibold text-white">Backtests</h1>
        <p className="mt-1 max-w-3xl text-sm text-slate-400">
          Test a strategy on a private copy of the market — the real matching engine and the same simulated traders, with
          time running as fast as the strategy can keep up. The same <em>seed</em> always produces the same market, so you can
          change one thing and compare fairly.
        </p>
      </div>
      <ErrorNote message={error} />

      <div className="grid gap-4 lg:grid-cols-[340px_minmax(0,1fr)]">
        {/* ------------------------------------------------ run form */}
        <Panel title="Run a backtest">
          <form onSubmit={run} className="flex flex-col gap-3 p-4">
            <label className="flex flex-col gap-1 text-xs text-slate-400">
              Strategy
              <select
                value={form.strategy}
                onChange={(e) => setForm({ ...form, strategy: e.target.value, params: {} })}
                className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100"
              >
                {strategies.map((s) => <option key={s.key} value={s.key}>{s.label}</option>)}
              </select>
            </label>
            {strategy && <p className="text-xs leading-relaxed text-slate-500">{strategy.description}</p>}

            <div className="flex flex-col gap-1 text-xs text-slate-400">
              Market
              <div className="flex gap-1">
                {(markets ?? ['AAPL']).map((s) => (
                  <button
                    key={s}
                    type="button"
                    onClick={() => setForm({ ...form, symbol: s })}
                    className={`flex-1 rounded-md py-1.5 text-sm font-semibold ${form.symbol === s ? 'bg-slate-700 text-white' : 'bg-slate-950 text-slate-400 hover:text-slate-200'}`}
                  >
                    {s}
                  </button>
                ))}
              </div>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <label className="flex flex-col gap-1 text-xs text-slate-400">
                Simulated time
                <select
                  value={form.durationSeconds}
                  onChange={(e) => setForm({ ...form, durationSeconds: Number(e.target.value) })}
                  className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100"
                >
                  {DURATIONS.map((d) => <option key={d.seconds} value={d.seconds}>{d.label}</option>)}
                </select>
              </label>
              <label className="flex flex-col gap-1 text-xs text-slate-400" title="Same seed = same market. Leave empty for a random one.">
                Seed
                <input
                  value={form.seed}
                  onChange={(e) => setForm({ ...form, seed: e.target.value.replace(/[^0-9]/g, '') })}
                  placeholder="random"
                  className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-slate-100 placeholder:text-slate-600"
                />
              </label>
            </div>

            {strategy?.params.map((p) => (
              <label key={p.name} className="flex flex-col gap-1 text-xs text-slate-400">
                {p.label}
                <input
                  inputMode="decimal"
                  value={form.params[p.name] ?? String(p.default)}
                  onChange={(e) => setForm({ ...form, params: { ...form.params, [p.name]: e.target.value.replace(/[^0-9.]/g, '') } })}
                  className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-slate-100"
                />
              </label>
            ))}

            <button
              type="submit"
              disabled={running !== null || !strategy}
              className="mt-1 rounded-lg bg-sky-400 py-2.5 text-sm font-bold text-slate-950 hover:brightness-110 disabled:opacity-60"
            >
              {running !== null ? `Simulating… ${running}s` : 'Run backtest'}
            </button>
            <p className="text-[11px] text-slate-500">Starts with £100,000. An hour of market usually takes a few seconds.</p>
          </form>
        </Panel>

        {/* ------------------------------------------------ comparison */}
        <div className="flex min-w-0 flex-col gap-4">
          <Panel title="Return over time" right={<span className="text-[11px] text-slate-500">tick up to {MAX_COMPARE} runs below to compare</span>}>
            <div className="h-[300px] p-2">
              {lines.length ? <EquityChart lines={lines} /> : <Empty>Run a backtest, or tick runs in the list below.</Empty>}
            </div>
          </Panel>

          {selectedRuns.length > 0 && (
            <Panel title="Compare">
              <div className="overflow-x-auto">
                <table className="w-full text-xs">
                  <thead className="text-[10px] uppercase tracking-wider text-slate-500">
                    <tr className="text-right">
                      <th className="px-4 py-2 text-left font-medium">Run</th>
                      <th className="px-2 py-2 font-medium">Return</th>
                      <th className="px-2 py-2 font-medium" title="Your return minus buying and holding the same market">vs buy &amp; hold</th>
                      <th className="px-2 py-2 font-medium" title="Largest fall from a peak">Max drawdown</th>
                      <th className="px-2 py-2 font-medium" title="Return per unit of risk, annualised — compare runs of the same length">Sharpe</th>
                      <th className="px-2 py-2 font-medium" title="Share of selling fills that locked in a profit">Win rate</th>
                      <th className="px-2 py-2 font-medium">Fills</th>
                      <th className="px-2 py-2 font-medium" title="Exchange fees paid (0.02% maker, 0.10% taker)">Fees</th>
                      <th className="px-4 py-2 font-medium">Final equity</th>
                    </tr>
                  </thead>
                  <tbody className="font-mono">
                    {selectedRuns.map((r, i) => {
                      const vs = versusBuyAndHold(r.metrics, r.symbol);
                      return (
                        <tr key={r.id} className="border-t border-slate-800/70 text-right">
                          <td className="px-4 py-1.5 text-left font-sans text-slate-200">
                            <span className="mr-2 inline-block h-2.5 w-2.5 rounded-full" style={{ background: SERIES_COLORS[i % SERIES_COLORS.length] }} />
                            {r.name}
                          </td>
                          <td className={`px-2 py-1.5 font-semibold ${tone(r.metrics.totalReturnPct)}`}>{fmtPct(r.metrics.totalReturnPct)}</td>
                          <td className={`px-2 py-1.5 ${tone(vs)}`}>{fmtPct(vs)}</td>
                          <td className="px-2 py-1.5 text-slate-300">{r.metrics.maxDrawdownPct.toFixed(2)}%</td>
                          <td className="px-2 py-1.5 text-slate-300">{r.metrics.sharpe?.toFixed(2) ?? '—'}</td>
                          <td className="px-2 py-1.5 text-slate-300">{r.metrics.winRatePct === null ? '—' : `${r.metrics.winRatePct.toFixed(0)}%`}</td>
                          <td className="px-2 py-1.5 text-slate-400">{fmtQty(r.metrics.fills)}</td>
                          <td className="px-2 py-1.5 text-slate-400">{isPreFees(r.metrics) ? 'none' : fmtMoney(r.metrics.feesPaid)}</td>
                          <td className="px-4 py-1.5 text-slate-200">{fmtMoney(r.metrics.finalEquity)}</td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </Panel>
          )}
        </div>
      </div>

      {/* ------------------------------------------------ all runs */}
      <Panel title={`Your backtests (${runs?.length ?? 0})`}>
        {!runs ? (
          <Empty>Loading…</Empty>
        ) : runs.length === 0 ? (
          <Empty>No backtests yet — run one above.</Empty>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-xs">
              <thead className="text-[10px] uppercase tracking-wider text-slate-500">
                <tr className="text-right">
                  <th className="w-10 px-4 py-2" />
                  <th className="px-2 py-2 text-left font-medium">Run</th>
                  <th className="px-2 py-2 text-left font-medium">From</th>
                  <th className="px-2 py-2 font-medium">Length</th>
                  <th className="px-2 py-2 font-medium">Seed</th>
                  <th className="px-2 py-2 font-medium">Return</th>
                  <th className="px-2 py-2 font-medium">Max DD</th>
                  <th className="px-2 py-2 font-medium">Fills</th>
                  <th className="px-2 py-2 font-medium">When</th>
                  <th className="px-4 py-2" />
                </tr>
              </thead>
              <tbody>
                {runs.map((r) => (
                  <tr key={r.id} className={`border-t border-slate-800/70 text-right ${selected.includes(r.id) ? 'bg-slate-800/40' : ''}`}>
                    <td className="px-4 py-1.5">
                      <input
                        type="checkbox"
                        checked={selected.includes(r.id)}
                        onChange={() => toggle(r.id)}
                        aria-label={`Compare ${r.name}`}
                        className="accent-sky-400"
                      />
                    </td>
                    <td className="px-2 py-1.5 text-left text-slate-200">
                      {r.name}
                      {isPreFees(r.metrics) && (
                        <span
                          className="ml-2 rounded bg-amber-400/15 px-1.5 py-0.5 text-[10px] font-semibold text-amber-300"
                          title="Run before the exchange charged fees: its returns are not directly comparable with newer runs"
                        >
                          before fees
                        </span>
                      )}
                    </td>
                    <td className="px-2 py-1.5 text-left">
                      <span className={`rounded px-1.5 py-0.5 text-[10px] font-semibold ${r.source === 'sdk' ? 'bg-violet-400/15 text-violet-300' : 'bg-sky-400/15 text-sky-300'}`}>
                        {r.source === 'sdk' ? 'Python' : 'Web'}
                      </span>
                    </td>
                    <td className="px-2 py-1.5 font-mono text-slate-400">{durationLabel(r.metrics.simulatedMinutes)}</td>
                    <td className="px-2 py-1.5 font-mono text-slate-500">{r.seed}</td>
                    <td className={`px-2 py-1.5 font-mono font-semibold ${tone(r.metrics.totalReturnPct)}`}>{fmtPct(r.metrics.totalReturnPct)}</td>
                    <td className="px-2 py-1.5 font-mono text-slate-400">{r.metrics.maxDrawdownPct.toFixed(2)}%</td>
                    <td className="px-2 py-1.5 font-mono text-slate-400">{fmtQty(r.metrics.fills)}</td>
                    <td className="px-2 py-1.5 text-slate-500">{new Date(r.createdAt).toLocaleString('en-GB', { dateStyle: 'short', timeStyle: 'short' })}</td>
                    <td className="whitespace-nowrap px-4 py-1.5">
                      {r.source === 'web' && (
                        <button onClick={() => rerun(r)} className="mr-2 text-[11px] text-sky-300 hover:underline" title="Load these settings and seed into the form">
                          Re-run
                        </button>
                      )}
                      <button onClick={() => remove(r.id)} className="text-[11px] text-slate-500 hover:text-down">Delete</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>

      <Panel title="Your own strategy (Python)">
        <div className="space-y-2 p-4 text-sm text-slate-400">
          <p>
            Write a <code className="text-slate-200">Strategy</code> class with the SDK in <code className="text-slate-200">sdk/python</code>,
            backtest it locally and save the result here with <code className="text-slate-200">--upload</code>:
          </p>
          <pre className="overflow-x-auto rounded-lg bg-slate-950 p-3 font-mono text-xs text-slate-300">
{`cd sdk/python
python -m exchange_sim backtest examples/mean_reversion.py --seed 42 --upload --user <your username>`}
          </pre>
        </div>
      </Panel>
    </div>
  );
}
