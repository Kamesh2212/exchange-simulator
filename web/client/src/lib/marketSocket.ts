// One shared WebSocket to the gateway for live market data, with automatic reconnect and
// re-subscription. Components subscribe per symbol through the useMarket hook.
import type { Book, Candle, Trade } from './types';

export type MarketMessage =
  | { type: 'snapshot'; symbol: string; depth: Book; trades: Trade[] }
  | ({ type: 'depth' } & Book)
  | { type: 'trade'; trade: Trade }
  | { type: 'candle'; symbol: string; interval: number; candle: Candle };

type Listener = (msg: MarketMessage) => void;

/** idle: no page needs live data (nothing to show); connecting: wanted but not up; live: streaming. */
export type SocketStatus = 'idle' | 'connecting' | 'live';

class MarketSocket {
  private ws: WebSocket | null = null;
  private listeners = new Map<string, Set<Listener>>(); // symbol -> listeners
  private retry = 0;
  private statusListeners = new Set<(status: SocketStatus) => void>();
  private connected = false;
  status: SocketStatus = 'idle';

  subscribe(symbol: string, fn: Listener): () => void {
    let set = this.listeners.get(symbol);
    const first = !set;
    if (!set) this.listeners.set(symbol, (set = new Set()));
    set.add(fn);
    this.ensureOpen();
    if (first) this.send({ op: 'subscribe', symbols: [symbol] });
    this.publishStatus();
    return () => {
      set!.delete(fn);
      if (set!.size === 0) {
        this.listeners.delete(symbol);
        this.send({ op: 'unsubscribe', symbols: [symbol] });
      }
      this.publishStatus();
    };
  }

  onStatus(fn: (status: SocketStatus) => void): () => void {
    this.statusListeners.add(fn);
    fn(this.status);
    return () => this.statusListeners.delete(fn);
  }

  private ensureOpen() {
    if (this.ws && this.ws.readyState <= WebSocket.OPEN) return;
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    const ws = new WebSocket(`${proto}://${location.host}/ws`);
    this.ws = ws;
    ws.onopen = () => {
      this.retry = 0;
      this.setConnected(true);
      const symbols = [...this.listeners.keys()];
      if (symbols.length) ws.send(JSON.stringify({ op: 'subscribe', symbols }));
    };
    ws.onmessage = (e) => {
      const msg = JSON.parse(e.data) as MarketMessage;
      const symbol = msg.type === 'trade' ? msg.trade.symbol : msg.symbol;
      this.listeners.get(symbol)?.forEach((fn) => fn(msg));
    };
    ws.onclose = () => {
      this.setConnected(false);
      if (this.listeners.size === 0) return;
      const delay = Math.min(10_000, 500 * 2 ** this.retry++);
      setTimeout(() => this.ensureOpen(), delay);
    };
  }

  private send(msg: unknown) {
    if (this.ws?.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify(msg));
  }

  private setConnected(v: boolean) {
    this.connected = v;
    this.publishStatus();
  }

  private publishStatus() {
    const next: SocketStatus = this.listeners.size === 0 ? 'idle' : this.connected ? 'live' : 'connecting';
    if (next === this.status) return;
    this.status = next;
    this.statusListeners.forEach((fn) => fn(next));
  }
}

export const marketSocket = new MarketSocket();
