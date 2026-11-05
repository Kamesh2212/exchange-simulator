import { useEffect, useRef } from 'react';
import { ColorType, createChart, LineSeries, type IChartApi, type UTCTimestamp } from 'lightweight-charts';
import { returnSeries } from '../lib/backtests';
import type { BacktestMetrics } from '../lib/types';

export interface EquityLine {
  id: string;
  color: string;
  metrics: BacktestMetrics;
}

/** % return over simulated time for one or more backtests, overlaid for comparison. */
export function EquityChart({ lines }: { lines: EquityLine[] }) {
  const el = useRef<HTMLDivElement>(null);
  const chart = useRef<IChartApi | null>(null);

  useEffect(() => {
    if (!el.current) return;
    const c = createChart(el.current, {
      autoSize: true,
      layout: { background: { type: ColorType.Solid, color: 'transparent' }, textColor: '#94a3b8', fontSize: 11, attributionLogo: false },
      grid: { vertLines: { color: '#1e293b' }, horzLines: { color: '#1e293b' } },
      rightPriceScale: { borderColor: '#334155' },
      // x axis = simulated time since the start of the run
      timeScale: { borderColor: '#334155', timeVisible: true, secondsVisible: false, tickMarkFormatter: (t: number) => elapsed(t) },
      localization: { priceFormatter: (v: number) => `${v >= 0 ? '+' : ''}${v.toFixed(2)}%`, timeFormatter: elapsed },
      crosshair: { mode: 0 },
    });
    chart.current = c;
    return () => {
      c.remove();
      chart.current = null;
    };
  }, []);

  useEffect(() => {
    const c = chart.current;
    if (!c) return;
    const series = lines.map((l) => {
      const s = c.addSeries(LineSeries, { color: l.color, lineWidth: 2, priceLineVisible: false, lastValueVisible: true });
      s.setData(returnSeries(l.metrics).map((p) => ({ time: p.time as UTCTimestamp, value: p.value })));
      return s;
    });
    c.timeScale().fitContent();
    return () => series.forEach((s) => c.removeSeries(s));
  }, [lines]);

  return <div ref={el} className="h-full w-full" />;
}

function elapsed(t: number): string {
  const h = Math.floor(t / 3600);
  const m = Math.floor((t % 3600) / 60);
  return `${h}h ${String(m).padStart(2, '0')}m`;
}
