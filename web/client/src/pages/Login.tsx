import { useState, type FormEvent } from 'react';
import { useAuth } from '../lib/auth';
import { ErrorNote } from '../components/ui';

export function Login() {
  const { login, register } = useAuth();
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await (mode === 'login' ? login(username, password) : register(username, password));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Something went wrong');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex min-h-full items-center justify-center p-4">
      <div className="grid w-full max-w-4xl overflow-hidden rounded-2xl border border-slate-800 bg-slate-900/60 md:grid-cols-2">
        <div className="hidden flex-col justify-between bg-gradient-to-br from-emerald-500/15 via-slate-900 to-slate-900 p-8 md:flex">
          <div>
            <svg viewBox="0 0 32 32" className="h-10 w-10" aria-hidden>
              <rect width="32" height="32" rx="6" fill="#0f172a" />
              <path d="M6 22l6-7 5 4 9-11" stroke="#34d399" strokeWidth="3" fill="none" strokeLinecap="round" strokeLinejoin="round" />
            </svg>
            <h1 className="mt-6 text-3xl font-semibold leading-tight text-white">Trade a live market.<br />Find out if you'd win.</h1>
          </div>
          <ul className="space-y-3 text-sm text-slate-300">
            <li>📈 A real order book and matching engine, with market makers, trend followers and insiders trading around you.</li>
            <li>💷 Start with <span className="font-semibold text-white">£100,000</span> of play money.</li>
            <li>🏆 Climb the leaderboard against other players and the simulated traders.</li>
          </ul>
        </div>

        <form onSubmit={submit} className="flex flex-col gap-4 p-8">
          <div className="flex gap-1 rounded-lg bg-slate-950 p-1">
            {(['login', 'register'] as const).map((m) => (
              <button
                key={m}
                type="button"
                onClick={() => { setMode(m); setError(null); }}
                className={`flex-1 rounded-md py-1.5 text-sm font-semibold ${mode === m ? 'bg-slate-700 text-white' : 'text-slate-400'}`}
              >
                {m === 'login' ? 'Sign in' : 'Create account'}
              </button>
            ))}
          </div>

          <label className="flex flex-col gap-1 text-xs text-slate-400">
            Username
            <input
              autoComplete="username"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 outline-none focus:border-slate-500"
            />
          </label>
          <label className="flex flex-col gap-1 text-xs text-slate-400">
            Password
            <input
              type="password"
              autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 outline-none focus:border-slate-500"
            />
          </label>
          {mode === 'register' && (
            <p className="text-xs text-slate-500">3–20 letters, digits or _ for the username; at least 8 characters for the password.</p>
          )}
          <ErrorNote message={error} />
          <button
            type="submit"
            disabled={busy}
            className="mt-2 rounded-lg bg-up py-2.5 text-sm font-bold text-slate-950 hover:brightness-110 disabled:opacity-50"
          >
            {busy ? '…' : mode === 'login' ? 'Sign in' : 'Create account & get £100,000'}
          </button>
        </form>
      </div>
    </div>
  );
}
