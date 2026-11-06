import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api } from '../lib/api';
import { fmtPct, fmtPrice, fmtQty, isWorking, tone } from '../lib/format';
import { useMarket, usePoll } from '../lib/hooks';
import { OrderBook } from '../components/OrderBook';
import { OrderTicket } from '../components/OrderTicket';
import { PhaseBanner } from '../components/PhaseBanner';
import { OrdersTable } from '../components/Orders';
import { PositionsTable } from '../components/Positions';
import { PriceChart } from '../components/PriceChart';
import { TradeTape } from '../components/TradeTape';
import { Panel, Stat } from '../components/ui';

export function Trade() {
  const [params, setParams] = useSearchParams();
  const { data: markets } = usePoll(api.markets, 30_000);
  const symbol = params.get('symbol') ?? markets?.[0] ?? 'AAPL';
  const setSymbol = (s: string) => setParams({ symbol: s });

  const { book, trades } = useMarket(symbol);
  const { data: quote } = usePoll(() => api.quote(symbol), 4000, [symbol]);
  const { data: portfolio, refresh: refreshPortfolio } = usePoll(api.portfolio, 2000);
  const { data: orders, refresh: refreshOrders } = usePoll(api.orders, 2000);
  const [picked, setPicked] = useState<number | null>(null);
  const [tab, setTab] = useState<'open' | 'positions' | 'history'>('open');

  useEffect(() => setPicked(null), [symbol]);

  const last = trades[0]?.price ?? quote?.price ?? null;
  const change = quote && last ? ((last - quote.open) / quote.open) * 100 : null;
  const openOrders = (orders ?? []).filter((o) => isWorking(o.status));

  const refreshAccount = () => {
    refreshOrders();
    refreshPortfolio();
  };

  return (
    <div className="flex flex-col gap-4">
      {/* symbol picker + quote */}
      <div className="flex flex-wrap items-center gap-x-8 gap-y-3 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-3">
        <div className="flex gap-1">
          {(markets ?? [symbol]).map((s) => (
            <button
              key={s}
              onClick={() => setSymbol(s)}
              className={`rounded-lg px-3 py-1.5 text-sm font-semibold ${s === symbol ? 'bg-slate-700 text-white' : 'text-slate-400 hover:bg-slate-800 hover:text-slate-200'}`}
            >
              {s}
            </button>
          ))}
        </div>
        <div className="flex items-baseline gap-3">
          <span className="font-mono text-2xl font-semibold text-white">{fmtPrice(last)}</span>
          <span className={`font-mono text-sm font-semibold ${tone(change)}`}>{fmtPct(change)}</span>
        </div>
        <div className="flex flex-wrap gap-6">
          <Stat label="Open" value={fmtPrice(quote?.open)} hint="First trade of the day" />
          <Stat label="High" value={fmtPrice(quote?.high)} />
          <Stat label="Low" value={fmtPrice(quote?.low)} />
          <Stat label="Volume" value={fmtQty(quote?.volume)} hint="Shares traded today" />
          <Stat label="Bid" value={fmtPrice(book.bids[0]?.price)} className="text-up" hint="Highest price a buyer is offering" />
          <Stat label="Ask" value={fmtPrice(book.asks[0]?.price)} className="text-down" hint="Lowest price a seller is asking" />
        </div>
      </div>

      <PhaseBanner book={book} />

      {/* chart | book | ticket */}
      <div className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_280px_300px]">
        <Panel title={`${symbol} price`} className="h-[460px]">
          <PriceChart symbol={symbol} />
        </Panel>
        <Panel title="Order book" className="h-[460px] overflow-y-auto">
          <OrderBook book={book} onPick={setPicked} />
        </Panel>
        <Panel title="Place order">
          <OrderTicket symbol={symbol} book={book} portfolio={portfolio} pickedPrice={picked} lastPrice={last} onPlaced={refreshAccount} />
        </Panel>
      </div>

      {/* account | tape */}
      <div className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_280px]">
        <Panel
          title={
            <div className="flex gap-4 normal-case tracking-normal">
              {([
                ['open', `Open orders (${openOrders.length})`],
                ['positions', `Positions (${portfolio?.positions.length ?? 0})`],
                ['history', 'Order history'],
              ] as const).map(([key, label]) => (
                <button
                  key={key}
                  onClick={() => setTab(key)}
                  className={`text-xs font-semibold ${tab === key ? 'text-white' : 'text-slate-500 hover:text-slate-300'}`}
                >
                  {label}
                </button>
              ))}
            </div>
          }
          className="min-h-[240px]"
        >
          {tab === 'open' && <OrdersTable orders={openOrders} onChange={refreshAccount} compact />}
          {tab === 'positions' && <PositionsTable positions={portfolio?.positions ?? []} onSelect={setSymbol} />}
          {tab === 'history' && <OrdersTable orders={orders ?? []} onChange={refreshAccount} />}
        </Panel>
        <Panel title="Recent trades" className="h-[320px] overflow-y-auto">
          <TradeTape trades={trades} />
        </Panel>
      </div>
    </div>
  );
}
