import { useNavigate } from 'react-router-dom';
import { api } from '../lib/api';
import { fmtMoney, fmtPct, fmtSignedMoney, tone } from '../lib/format';
import { usePoll } from '../lib/hooks';
import { OrdersTable } from '../components/Orders';
import { PositionsTable } from '../components/Positions';
import { ErrorNote, Panel } from '../components/ui';

function Card({ label, value, sub, className = '', hint }: {
  label: string; value: string; sub?: string; className?: string; hint?: string;
}) {
  return (
    <div className="rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-3" title={hint}>
      <div className="text-[11px] uppercase tracking-wider text-slate-500">{label}</div>
      <div className={`mt-1 font-mono text-xl font-semibold ${className || 'text-white'}`}>{value}</div>
      {sub && <div className="mt-0.5 text-xs text-slate-500">{sub}</div>}
    </div>
  );
}

export function Portfolio() {
  const navigate = useNavigate();
  const { data: p, error } = usePoll(api.portfolio, 3000);
  const { data: orders, refresh } = usePoll(api.orders, 3000);

  if (!p) return <ErrorNote message={error} />;
  const returnPct = (p.totalPnl / p.startingCash) * 100;

  return (
    <div className="flex flex-col gap-4">
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <Card
          label="Account value"
          value={fmtMoney(p.totalPortfolioValue)}
          sub={`started with ${fmtMoney(p.startingCash)}`}
          hint="Cash plus the current value of everything you own"
        />
        <Card
          label="Total profit / loss"
          value={fmtSignedMoney(p.totalPnl)}
          sub={`${fmtPct(returnPct)} return`}
          className={tone(p.totalPnl)}
        />
        <Card
          label="Realized P&L"
          value={fmtSignedMoney(p.realizedPnl)}
          sub={`locked in by selling, after ${fmtMoney(p.feesPaid ?? 0)} fees`}
          className={tone(p.realizedPnl)}
          hint="Profit or loss on shares you have sold, minus every exchange fee you have paid"
        />
        <Card
          label="Unrealized P&L"
          value={fmtSignedMoney(p.totalUnrealizedPnl)}
          sub="on shares you still hold"
          className={tone(p.totalUnrealizedPnl)}
        />
        <Card label="Cash" value={fmtMoney(p.cashBalance)} />
        <Card
          label="Available to trade"
          value={fmtMoney(p.availableCash)}
          sub="cash not held for open orders"
        />
        <Card
          label="Reserved"
          value={fmtMoney(p.reservedCash)}
          sub="held for open buy orders"
          hint="Set aside when you place a buy order, released when it fills or is cancelled"
        />
        <Card label="Shares value" value={fmtMoney(p.totalMarketValue)} sub={`${p.positions.length} position${p.positions.length === 1 ? '' : 's'}`} />
      </div>

      <Panel title="Positions">
        <PositionsTable positions={p.positions} onSelect={(s) => navigate(`/?symbol=${s}`)} />
      </Panel>
      <Panel title="Order history">
        <OrdersTable orders={orders ?? []} onChange={refresh} />
      </Panel>
    </div>
  );
}
