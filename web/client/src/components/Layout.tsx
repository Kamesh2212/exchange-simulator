import { NavLink, Outlet } from 'react-router-dom';
import { api } from '../lib/api';
import { useAuth } from '../lib/auth';
import { fmtMoney, fmtSignedMoney, tone } from '../lib/format';
import { useSocketStatus, usePoll } from '../lib/hooks';

const links = [
  { to: '/', label: 'Trade' },
  { to: '/portfolio', label: 'Portfolio' },
  { to: '/backtests', label: 'Backtests' },
  { to: '/leaderboard', label: 'Leaderboard' },
  { to: '/market', label: 'Market' },
];

export function Layout() {
  const { user, logout } = useAuth();
  const socket = useSocketStatus();
  const { data: portfolio } = usePoll(api.portfolio, 3000);

  return (
    <div className="flex min-h-full flex-col">
      <header className="sticky top-0 z-20 border-b border-slate-800 bg-slate-950/90 backdrop-blur">
        <div className="mx-auto flex max-w-[1600px] flex-wrap items-center gap-x-6 gap-y-2 px-4 py-2.5">
          <div className="flex items-center gap-2">
            <svg viewBox="0 0 32 32" className="h-6 w-6" aria-hidden>
              <rect width="32" height="32" rx="6" fill="#0f172a" />
              <path d="M6 22l6-7 5 4 9-11" stroke="#34d399" strokeWidth="3" fill="none" strokeLinecap="round" strokeLinejoin="round" />
            </svg>
            <span className="font-semibold text-white">Exchange Simulator</span>
          </div>

          <nav className="flex gap-1">
            {links.map((l) => (
              <NavLink
                key={l.to}
                to={l.to}
                end={l.to === '/'}
                className={({ isActive }) =>
                  `rounded-lg px-3 py-1.5 text-sm font-medium ${isActive ? 'bg-slate-800 text-white' : 'text-slate-400 hover:text-slate-200'}`
                }
              >
                {l.label}
              </NavLink>
            ))}
          </nav>

          <div className="ml-auto flex items-center gap-5 text-sm">
            {portfolio && (
              <div className="hidden items-center gap-5 sm:flex">
                <div className="text-right">
                  <div className="text-[10px] uppercase tracking-wider text-slate-500">Account value</div>
                  <div className="font-mono font-semibold text-white">{fmtMoney(portfolio.totalPortfolioValue)}</div>
                </div>
                <div className="text-right">
                  <div className="text-[10px] uppercase tracking-wider text-slate-500">Total P&amp;L</div>
                  <div className={`font-mono font-semibold ${tone(portfolio.totalPnl)}`}>{fmtSignedMoney(portfolio.totalPnl)}</div>
                </div>
              </div>
            )}
            {socket !== 'idle' && (
              <span
                className={`flex items-center gap-1.5 text-xs ${socket === 'live' ? 'text-up' : 'text-amber-300'}`}
                title={socket === 'live' ? 'Live market data connected' : 'Connecting to live data…'}
              >
                <span className={`h-2 w-2 rounded-full ${socket === 'live' ? 'bg-up' : 'animate-pulse bg-amber-300'}`} />
                {socket === 'live' ? 'Live' : 'Connecting'}
              </span>
            )}
            <span className="text-slate-400">{user?.username}</span>
            <button onClick={logout} className="text-slate-500 hover:text-slate-200">Sign out</button>
          </div>
        </div>
      </header>
      <main className="mx-auto w-full max-w-[1600px] flex-1 p-4">
        <Outlet />
      </main>
      <footer className="mx-auto w-full max-w-[1600px] px-4 pb-4 text-[11px] leading-relaxed text-slate-600">
        Exchange Simulator · MIT License · Play money only, not investment advice.{' '}
        Charts: TradingView Lightweight Charts™, Copyright (c) 2025 TradingView, Inc.{' '}
        <a href="https://www.tradingview.com/" target="_blank" rel="noreferrer" className="underline hover:text-slate-400">
          tradingview.com
        </a>
        {' '}· FIX engine: this product includes software developed by quickfixengine.org (
        <a href="http://www.quickfixengine.org/" target="_blank" rel="noreferrer" className="underline hover:text-slate-400">
          quickfixengine.org
        </a>
        ).
      </footer>
    </div>
  );
}
