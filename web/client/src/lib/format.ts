// Display helpers. Pure functions — see format.test.ts.

const money = new Intl.NumberFormat('en-GB', { style: 'currency', currency: 'GBP', minimumFractionDigits: 2, maximumFractionDigits: 2 });
const num2 = new Intl.NumberFormat('en-GB', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const int = new Intl.NumberFormat('en-GB', { maximumFractionDigits: 0 });

export function fmtMoney(v: number | null | undefined): string {
  return v === null || v === undefined || Number.isNaN(v) ? '—' : money.format(v);
}

export function fmtPrice(v: number | null | undefined): string {
  return v === null || v === undefined || Number.isNaN(v) ? '—' : num2.format(v);
}

export function fmtQty(v: number | null | undefined): string {
  return v === null || v === undefined || Number.isNaN(v) ? '—' : int.format(v);
}

/** "+1.25%" / "-0.40%" — always signed so direction is obvious. */
export function fmtPct(v: number | null | undefined): string {
  if (v === null || v === undefined || Number.isNaN(v)) return '—';
  return `${v > 0 ? '+' : ''}${num2.format(v)}%`;
}

/** Signed money: "+£12.30" / "-£4.00". */
export function fmtSignedMoney(v: number | null | undefined): string {
  if (v === null || v === undefined || Number.isNaN(v)) return '—';
  return `${v > 0 ? '+' : v < 0 ? '-' : ''}${money.format(Math.abs(v))}`;
}

/** Tailwind text colour for a gain/loss. */
export function tone(v: number | null | undefined): string {
  if (!v) return 'text-slate-300';
  return v > 0 ? 'text-up' : 'text-down';
}

export function fmtTime(ms: number): string {
  return new Date(ms).toLocaleTimeString('en-GB', { hour12: false });
}

const STATUS_LABELS: Record<string, string> = {
  PENDING: 'Pending',
  EXECUTING: 'Working',
  PARTIALLY_FILLED: 'Part filled',
  PENDING_CANCEL: 'Cancelling',
  FILLED: 'Filled',
  CANCELLED: 'Cancelled',
  FAILED: 'Rejected',
};

export function statusLabel(s: string): string {
  return STATUS_LABELS[s] ?? s;
}

export function isWorking(s: string): boolean {
  return s === 'EXECUTING' || s === 'PARTIALLY_FILLED' || s === 'PENDING_CANCEL' || s === 'PENDING';
}
