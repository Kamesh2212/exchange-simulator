import { useCallback, useEffect, useRef, useState } from 'react';
import { marketSocket, type MarketMessage } from './marketSocket';
import type { Book, Trade } from './types';

/** Live order book and trade tape for one symbol. */
export function useMarket(symbol: string) {
  const [book, setBook] = useState<Book>({ symbol, bids: [], asks: [] });
  const [trades, setTrades] = useState<Trade[]>([]);

  useEffect(() => {
    setBook({ symbol, bids: [], asks: [] });
    setTrades([]);
    return marketSocket.subscribe(symbol, (msg: MarketMessage) => {
      if (msg.type === 'snapshot') {
        setBook(msg.depth);
        setTrades(msg.trades);
      } else if (msg.type === 'depth') {
        setBook({ symbol: msg.symbol, bids: msg.bids, asks: msg.asks });
      } else if (msg.type === 'trade') {
        setTrades((prev) => [msg.trade, ...prev].slice(0, 60));
      }
    });
  }, [symbol]);

  return { book, trades };
}

export function useSocketStatus() {
  const [status, setStatus] = useState(marketSocket.status);
  useEffect(() => marketSocket.onStatus(setStatus), []);
  return status;
}

/**
 * Calls `fn` now and every `ms` while mounted (paused while the tab is hidden).
 * Returns the latest value, the latest error, and a manual refresh.
 */
export function usePoll<T>(fn: () => Promise<T>, ms: number, deps: unknown[] = []) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const fnRef = useRef(fn);
  fnRef.current = fn;

  const refresh = useCallback(async () => {
    try {
      setData(await fnRef.current());
      setError(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, []);

  useEffect(() => {
    setData(null);
    refresh();
    const id = setInterval(() => {
      if (document.visibilityState === 'visible') refresh();
    }, ms);
    return () => clearInterval(id);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ms, refresh, ...deps]);

  return { data, error, refresh };
}
