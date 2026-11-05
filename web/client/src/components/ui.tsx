// Small shared building blocks for the dark trading look.
import type { ReactNode } from 'react';

export function Panel({ title, right, children, className = '' }: {
  title?: ReactNode;
  right?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <section className={`flex min-h-0 flex-col rounded-xl border border-slate-800 bg-slate-900/60 ${className}`}>
      {title && (
        <header className="flex items-center justify-between gap-2 border-b border-slate-800 px-4 py-2.5">
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">{title}</h2>
          {right}
        </header>
      )}
      <div className="min-h-0 flex-1">{children}</div>
    </section>
  );
}

export function Stat({ label, value, hint, className = '' }: {
  label: string;
  value: ReactNode;
  hint?: string;
  className?: string;
}) {
  return (
    <div title={hint}>
      <div className="text-[11px] uppercase tracking-wider text-slate-500">{label}</div>
      <div className={`font-mono text-sm font-semibold ${className}`}>{value}</div>
    </div>
  );
}

export function SideBadge({ side }: { side: 'BUY' | 'SELL' }) {
  return (
    <span className={`rounded px-1.5 py-0.5 text-[11px] font-bold ${side === 'BUY' ? 'bg-up/15 text-up' : 'bg-down/15 text-down'}`}>
      {side}
    </span>
  );
}

export function Empty({ children }: { children: ReactNode }) {
  return <div className="px-4 py-8 text-center text-sm text-slate-500">{children}</div>;
}

export function ErrorNote({ message }: { message: string | null }) {
  if (!message) return null;
  return <div className="rounded-lg border border-down/30 bg-down/10 px-3 py-2 text-sm text-down">{message}</div>;
}
