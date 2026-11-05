import { useEffect, useRef, useState } from 'react';
import {
  CandlestickSeries,
  ColorType,
  createChart,
  HistogramSeries,
  type IChartApi,
  type ISeriesApi,
  type UTCTimestamp,
} from 'lightweight-charts';
import { api } from '../lib/api';
import { marketSocket } from '../lib/marketSocket';
import type { Candle } from '../lib/types';

const INTERVALS = { '5s': 5_000, '1m': 60_000 } as const;
type IntervalKey = keyof typeof INTERVALS;

const UP = '#34d399';
const DOWN = '#fb7185';

const toBar = (c: Candle) => ({
  time: (c.time / 1000) as UTCTimestamp,
  open: c.open,
  high: c.high,
  low: c.low,
  close: c.close,
});
const toVol = (c: Candle) => ({
  time: (c.time / 1000) as UTCTimestamp,
  value: c.volume,
  color: c.close >= c.open ? 'rgba(52,211,153,0.35)' : 'rgba(251,113,133,0.35)',
});

/** Candlestick + volume chart: history from MongoDB, live candles over WebSocket. */
export function PriceChart({ symbol }: { symbol: string }) {
  const el = useRef<HTMLDivElement>(null);
  const chart = useRef<IChartApi | null>(null);
  const candles = useRef<ISeriesApi<'Candlestick'> | null>(null);
  const volume = useRef<ISeriesApi<'Histogram'> | null>(null);
  const [interval, setChartInterval] = useState<IntervalKey>('5s');
  const [empty, setEmpty] = useState(false);

  // create the chart once
  useEffect(() => {
    if (!el.current) return;
    const c = createChart(el.current, {
      autoSize: true,
      layout: {
        background: { type: ColorType.Solid, color: 'transparent' },
        textColor: '#94a3b8',
        fontSize: 11,
        attributionLogo: false,
      },
      grid: { vertLines: { color: '#1e293b' }, horzLines: { color: '#1e293b' } },
      rightPriceScale: { borderColor: '#334155' },
      timeScale: { borderColor: '#334155', timeVisible: true, secondsVisible: true },
      crosshair: { mode: 0 },
    });
    candles.current = c.addSeries(CandlestickSeries, {
      upColor: UP, downColor: DOWN, borderUpColor: UP, borderDownColor: DOWN, wickUpColor: UP, wickDownColor: DOWN,
    });
    volume.current = c.addSeries(HistogramSeries, { priceScaleId: '', priceFormat: { type: 'volume' } });
    volume.current.priceScale().applyOptions({ scaleMargins: { top: 0.82, bottom: 0 } });
    chart.current = c;
    return () => {
      c.remove();
      chart.current = null;
    };
  }, []);

  // load history and follow live candles for the chosen symbol/interval
  useEffect(() => {
    let cancelled = false;
    const ms = INTERVALS[interval];
    candles.current?.setData([]);
    volume.current?.setData([]);

    api.candles(symbol, interval).then(({ candles: list }) => {
      if (cancelled) return;
      candles.current?.setData(list.map(toBar));
      volume.current?.setData(list.map(toVol));
      setEmpty(list.length === 0);
      chart.current?.timeScale().scrollToRealTime();
    }).catch(() => setEmpty(true));

    const unsubscribe = marketSocket.subscribe(symbol, (msg) => {
      if (msg.type !== 'candle' || msg.interval !== ms) return;
      try {
        candles.current?.update(toBar(msg.candle));
        volume.current?.update(toVol(msg.candle));
        setEmpty(false);
      } catch {
        // an update older than the last bar (rare reordering) — ignore
      }
    });
    return () => {
      cancelled = true;
      unsubscribe();
    };
  }, [symbol, interval]);

  return (
    <div className="relative h-full min-h-[280px]">
      <div className="absolute right-3 top-2 z-10 flex gap-1 rounded-lg bg-slate-900/90 p-0.5">
        {(Object.keys(INTERVALS) as IntervalKey[]).map((k) => (
          <button
            key={k}
            onClick={() => setChartInterval(k)}
            className={`rounded-md px-2 py-0.5 text-xs font-medium ${interval === k ? 'bg-slate-700 text-white' : 'text-slate-400 hover:text-slate-200'}`}
          >
            {k}
          </button>
        ))}
      </div>
      {empty && (
        <div className="pointer-events-none absolute inset-0 z-10 flex items-center justify-center text-sm text-slate-500">
          Waiting for the first trades…
        </div>
      )}
      <div ref={el} className="absolute inset-0" />
    </div>
  );
}
