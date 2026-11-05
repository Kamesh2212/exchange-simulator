import { api } from '../lib/api';
import { useAuth } from '../lib/auth';
import { fmtMoney, fmtSignedMoney, tone } from '../lib/format';
import { usePoll } from '../lib/hooks';
import { Empty, ErrorNote, Panel } from '../components/ui';

const KIND: Record<string, { label: string; cls: string; about: string }> = {
  user: { label: 'Player', cls: 'bg-sky-400/15 text-sky-300', about: 'A real person' },
  'market-maker': { label: 'Market maker', cls: 'bg-violet-400/15 text-violet-300', about: 'Quotes both sides and earns the spread' },
  noise: { label: 'Noise', cls: 'bg-slate-400/15 text-slate-300', about: 'Trades randomly' },
  momentum: { label: 'Momentum', cls: 'bg-amber-400/15 text-amber-300', about: 'Follows trends' },
  'mean-reversion': { label: 'Mean reversion', cls: 'bg-teal-400/15 text-teal-300', about: 'Bets on moves reversing' },
  informed: { label: 'Informed', cls: 'bg-rose-400/15 text-rose-300', about: 'Knows the true value — the one to beat' },
};

export function Leaderboard() {
  const { user } = useAuth();
  const { data: rows, error } = usePoll(api.leaderboard, 5000);

  return (
    <div className="flex flex-col gap-4">
      <div>
        <h1 className="text-xl font-semibold text-white">Leaderboard</h1>
        <p className="mt-1 text-sm text-slate-400">
          Players are ranked by profit since they joined; simulated traders by profit since the market started.
        </p>
      </div>
      <ErrorNote message={error} />
      <Panel>
        {!rows ? (
          <Empty>Loading…</Empty>
        ) : (
          <table className="w-full text-sm">
            <thead className="text-[11px] uppercase tracking-wider text-slate-500">
              <tr className="text-right">
                <th className="w-12 px-4 py-2.5 text-left font-medium">#</th>
                <th className="px-2 py-2.5 text-left font-medium">Trader</th>
                <th className="px-2 py-2.5 text-left font-medium">Type</th>
                <th className="px-2 py-2.5 font-medium">Positions</th>
                <th className="px-2 py-2.5 font-medium">Account value</th>
                <th className="px-4 py-2.5 font-medium">Profit / loss</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => {
                const me = r.kind === 'user' && r.name === user?.username;
                const kind = KIND[r.kind] ?? { label: r.kind, cls: 'bg-slate-400/15 text-slate-300', about: '' };
                return (
                  <tr key={`${r.kind}-${r.name}`} className={`border-t border-slate-800/70 text-right ${me ? 'bg-sky-400/10' : ''}`}>
                    <td className="px-4 py-2 text-left font-mono text-slate-500">{r.rank}</td>
                    <td className="px-2 py-2 text-left font-medium text-slate-200">
                      {r.name}
                      {me && <span className="ml-2 text-xs text-sky-300">you</span>}
                    </td>
                    <td className="px-2 py-2 text-left">
                      <span className={`rounded px-1.5 py-0.5 text-[11px] font-semibold ${kind.cls}`} title={kind.about}>
                        {kind.label}
                      </span>
                    </td>
                    <td className="px-2 py-2 font-mono text-slate-400">{r.positions}</td>
                    <td className="px-2 py-2 font-mono text-slate-300">{r.value === null ? '—' : fmtMoney(r.value)}</td>
                    <td className={`px-4 py-2 font-mono font-semibold ${tone(r.pnl)}`}>{fmtSignedMoney(r.pnl)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </Panel>
    </div>
  );
}
