import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../lib/api';
import { fmtPct, fmtPrice, fmtQty, tone } from '../lib/format';
import { usePoll } from '../lib/hooks';
import { Empty, ErrorNote, Panel, Stat } from '../components/ui';

/** What the simulated market is doing — including the hidden fair value behind the scenes. */
export function Market() {
  const { data: status, error, refresh } = usePoll(api.simulator, 2000);
  const [sending, setSending] = useState<string | null>(null);
  const [newsError, setNewsError] = useState<string | null>(null);

  async function news(symbol: string, movePct: number) {
    setSending(`${symbol}${movePct}`);
    setNewsError(null);
    try {
      await api.news(symbol, movePct);
      refresh();
    } catch (e) {
      setNewsError(e instanceof Error ? e.message : 'Failed');
    } finally {
      setSending(null);
    }
  }

  if (!status) return error ? <ErrorNote message={`Market simulator unavailable: ${error}`} /> : <Empty>Loading…</Empty>;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-white">Market</h1>
          <p className="mt-1 max-w-2xl text-sm text-slate-400">
            {status.agents} simulated traders are active. Each stock has a hidden <em>fair value</em> that drifts and jumps on
            news; only the "informed" traders can see it, and their trading pulls the price towards it.
          </p>
        </div>
        <div className="flex gap-6 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-2">
          <Stat label="Status" value={status.running ? 'Running' : 'Paused'} className={status.running ? 'text-up' : 'text-amber-300'} />
          <Stat label="Orders sent" value={fmtQty(status.ordersSent)} />
          <Stat label="Fills" value={fmtQty(status.fills)} />
        </div>
      </div>
      <ErrorNote message={newsError} />

      <div className="grid gap-4 md:grid-cols-3">
        {status.instruments.map((i) => {
          const gap = i.lastTrade ? ((i.lastTrade - i.fairValue) / i.fairValue) * 100 : null;
          return (
            <Panel
              key={i.symbol}
              title={i.symbol}
              right={<Link to={`/?symbol=${i.symbol}`} className="text-xs text-sky-300 hover:underline">Trade →</Link>}
            >
              <div className="flex flex-col gap-4 p-4">
                <div className="font-mono text-3xl font-semibold text-white">{fmtPrice(i.lastTrade)}</div>
                <div className="grid grid-cols-3 gap-3">
                  <Stat label="Bid" value={fmtPrice(i.bestBid)} className="text-up" />
                  <Stat label="Ask" value={fmtPrice(i.bestAsk)} className="text-down" />
                  <Stat label="Spread" value={fmtPrice(i.spread)} />
                  <Stat label="Trades" value={fmtQty(i.trades)} />
                  <Stat label="Volume" value={fmtQty(i.volume)} />
                </div>
                <div className="rounded-lg border border-dashed border-slate-700 bg-slate-950/50 p-3">
                  <div className="text-[11px] uppercase tracking-wider text-slate-500">Behind the scenes</div>
                  <div className="mt-1 flex items-baseline justify-between">
                    <span className="text-sm text-slate-400">Fair value</span>
                    <span className="font-mono text-sm text-slate-200">{fmtPrice(i.fairValue)}</span>
                  </div>
                  <div className="flex items-baseline justify-between">
                    <span className="text-sm text-slate-400">Price vs fair value</span>
                    <span className="font-mono text-sm text-slate-200">{fmtPct(gap)}</span>
                  </div>
                </div>
                <div className="flex gap-2">
                  <button
                    onClick={() => news(i.symbol, 3)}
                    disabled={!!sending}
                    className="flex-1 rounded-lg border border-up/40 py-1.5 text-xs font-semibold text-up hover:bg-up/10 disabled:opacity-50"
                  >
                    Good news +3%
                  </button>
                  <button
                    onClick={() => news(i.symbol, -3)}
                    disabled={!!sending}
                    className="flex-1 rounded-lg border border-down/40 py-1.5 text-xs font-semibold text-down hover:bg-down/10 disabled:opacity-50"
                  >
                    Bad news −3%
                  </button>
                </div>
              </div>
            </Panel>
          );
        })}
      </div>

      <Panel title="News">
        {status.news.length === 0 ? (
          <Empty>No news yet. Random news hits each stock every ten minutes or so — or make some above.</Empty>
        ) : (
          <ul className="divide-y divide-slate-800">
            {status.news.map((n, idx) => (
              <li key={idx} className="flex items-center gap-4 px-4 py-2 text-sm">
                <span className="w-20 font-mono text-xs text-slate-500">{new Date(n.at).toLocaleTimeString('en-GB', { hour12: false })}</span>
                <span className="w-14 font-semibold text-slate-200">{n.symbol}</span>
                <span className={`font-mono ${tone(n.movePct)}`}>{fmtPct(n.movePct)}</span>
                <span className="text-xs text-slate-500">{n.manual ? 'triggered by a player' : 'random news'}</span>
              </li>
            ))}
          </ul>
        )}
      </Panel>
    </div>
  );
}
