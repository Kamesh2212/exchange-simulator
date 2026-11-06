import { useEffect, useState } from 'react';
import { fmtPrice, fmtQty } from '../lib/format';
import { phaseInfo } from '../lib/phase';
import type { Book } from '../lib/types';

/** Shown above the chart while the instrument is in an auction or halted; hidden otherwise. */
export function PhaseBanner({ book }: { book: Book }) {
  const [now, setNow] = useState(() => Date.now());
  const info = phaseInfo(book, now);

  useEffect(() => {
    if (!info) return;
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [info?.title]);

  if (!info) return null;
  return (
    <div className={`flex flex-wrap items-center gap-x-6 gap-y-1 rounded-xl border px-4 py-2.5 text-sm ${info.halted ? 'border-red-500/40 bg-red-500/10' : 'border-amber-400/40 bg-amber-400/10'}`}>
      <span className={`font-semibold ${info.halted ? 'text-red-300' : 'text-amber-300'}`}>{info.title}</span>
      <span className="text-slate-300">{info.detail}</span>
      {info.secondsLeft !== null && (
        <span className="font-mono text-slate-200" title="Time until the auction ends and trading resumes">
          resumes in {info.secondsLeft}s
        </span>
      )}
      <span className="font-mono text-slate-300" title="The price the auction would trade at if it ended now, and how many shares">
        indicative {book.indicativePrice ? `${fmtPrice(book.indicativePrice)} × ${fmtQty(book.indicativeVolume)}` : '— (no buyers and sellers cross yet)'}
      </span>
    </div>
  );
}
