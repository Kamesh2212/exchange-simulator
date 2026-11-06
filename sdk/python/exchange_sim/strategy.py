"""The Strategy base class and the Context it trades through.

Write a strategy once; run it as a backtest (``run_backtest``) or live (``run_live``)::

    class MyStrategy(Strategy):
        symbols = ["AAPL"]

        def on_tick(self, ctx):
            m = ctx.market("AAPL")
            if ctx.position("AAPL") == 0 and m.ask and m.ask < 185:
                ctx.buy("AAPL", 10)
"""
from __future__ import annotations

from collections import deque
from dataclasses import dataclass, field
from typing import Deque, Dict, List, Optional


@dataclass
class Market:
    """Public view of one symbol: best prices, last trade and the top of the book."""
    symbol: str
    bid: Optional[float] = None
    ask: Optional[float] = None
    last: Optional[float] = None
    bids: List[List[float]] = field(default_factory=list)  # [[price, quantity], ...] best first
    asks: List[List[float]] = field(default_factory=list)
    # OPENING_AUCTION, CONTINUOUS or HALTED. In an auction or halt only limit orders are
    # accepted (they trade together when it ends); market and IOC orders are rejected.
    phase: str = "CONTINUOUS"

    @property
    def is_open(self) -> bool:
        """True when orders trade as they arrive (not in an auction or a halt)."""
        return self.phase == "CONTINUOUS"

    @property
    def mid(self) -> Optional[float]:
        if self.bid is None or self.ask is None:
            return None
        return (self.bid + self.ask) / 2

    @property
    def spread(self) -> Optional[float]:
        if self.bid is None or self.ask is None:
            return None
        return self.ask - self.bid

    @property
    def price(self) -> Optional[float]:
        """Best single number for "the price": mid, else last trade."""
        return self.mid if self.mid is not None else self.last


@dataclass
class Fill:
    order_id: str
    symbol: str
    side: str        # "BUY" | "SELL"
    quantity: float
    price: float
    fee: float = 0.0  # exchange fee for this fill (0.02% maker / 0.10% taker)


@dataclass
class Order:
    """An order you placed. ``id`` is set once the exchange has accepted it."""
    symbol: str
    side: str
    type: str
    quantity: float
    price: Optional[float] = None
    id: Optional[str] = None
    remaining: Optional[float] = None
    rejected: Optional[str] = None
    stop: Optional[float] = None    # STOP / STOP_LIMIT: the trade price that sets it off


class Context:
    """Everything a strategy can see and do. Created by the runner; don't build one yourself."""

    HISTORY = 1000

    def __init__(self) -> None:
        self.tick: int = 0
        self.time: float = 0.0           # seconds since the strategy started
        self.cash: float = 0.0
        self.available_cash: float = 0.0
        self.equity: float = 0.0
        self.realized_pnl: float = 0.0   # after fees
        self.fees_paid: float = 0.0
        self.open_orders: List[Order] = []
        self._markets: Dict[str, Market] = {}
        self._positions: Dict[str, float] = {}
        self._avg_cost: Dict[str, float] = {}
        self._history: Dict[str, Deque[float]] = {}
        self._pending: List[Order] = []
        self._cancels: List[str] = []
        self._logs: List[str] = []

    # ---------------------------------------------------------------- reading

    def market(self, symbol: str) -> Market:
        return self._markets.get(symbol) or Market(symbol)

    @property
    def symbols(self) -> List[str]:
        return list(self._markets)

    def position(self, symbol: str) -> float:
        """Shares held (0 if none)."""
        return self._positions.get(symbol, 0.0)

    def average_cost(self, symbol: str) -> Optional[float]:
        return self._avg_cost.get(symbol)

    def history(self, symbol: str, n: Optional[int] = None) -> List[float]:
        """Recent prices (mid, else last), oldest first, one per callback. Handy for indicators."""
        h = list(self._history.get(symbol, ()))
        return h if n is None else h[-n:]

    # ---------------------------------------------------------------- acting

    def buy(self, symbol: str, quantity: float, price: Optional[float] = None, ioc: bool = False,
            fok: bool = False, stop: Optional[float] = None) -> Order:
        """
        Buy at market (no price), or with a limit price.

        - ``ioc=True``: fill what you can now, cancel the rest (needs a price)
        - ``fok=True``: fill all of it now, or none of it (needs a price)
        - ``stop=...``: wait until a trade at or above ``stop``, then buy at market
          (or, with a ``price``, place a limit order at it) — e.g. to buy a breakout
        """
        return self._order("BUY", symbol, quantity, price, ioc, fok, stop)

    def sell(self, symbol: str, quantity: float, price: Optional[float] = None, ioc: bool = False,
             fok: bool = False, stop: Optional[float] = None) -> Order:
        """Like :meth:`buy`. ``stop=...`` waits for a trade at or below it: a stop-loss."""
        return self._order("SELL", symbol, quantity, price, ioc, fok, stop)

    def cancel(self, order: "Order | str") -> None:
        order_id = order.id if isinstance(order, Order) else order
        if order_id:
            self._cancels.append(order_id)

    def cancel_all(self, symbol: Optional[str] = None) -> None:
        for o in self.open_orders:
            if symbol is None or o.symbol == symbol:
                self.cancel(o)

    def log(self, message: str) -> None:
        self._logs.append(f"[t={self.time:8.1f}s] {message}")

    # ---------------------------------------------------------------- runner side

    def _order(self, side: str, symbol: str, quantity: float, price: Optional[float], ioc: bool,
               fok: bool = False, stop: Optional[float] = None) -> Order:
        if stop is not None:
            if ioc or fok:
                raise ValueError("ioc / fok can't be combined with stop")
            otype = "STOP" if price is None else "STOP_LIMIT"
        elif price is None:
            if ioc or fok:
                raise ValueError("ioc / fok orders need a price")
            otype = "MARKET"
        else:
            otype = "IOC" if ioc else "FOK" if fok else "LIMIT"
        order = Order(symbol=symbol, side=side, type=otype, quantity=float(int(quantity)), price=price, stop=stop)
        self._pending.append(order)
        return order

    def _take_actions(self):
        pending, cancels = self._pending, self._cancels
        self._pending, self._cancels = [], []
        return pending, cancels

    def _record_prices(self) -> None:
        for s, m in self._markets.items():
            p = m.price
            if p is not None:
                self._history.setdefault(s, deque(maxlen=self.HISTORY)).append(p)


class Strategy:
    """Subclass and override what you need. All callbacks receive the Context."""

    #: symbols this strategy trades / watches
    symbols: List[str] = ["AAPL"]
    #: call on_tick every this many ticks in a backtest (1 tick = 0.25 simulated seconds)
    every: int = 4

    def on_start(self, ctx: Context) -> None:
        """Called once, before the first on_tick."""

    def on_tick(self, ctx: Context) -> None:
        """Called every ``every`` ticks. Read ctx.market(...), place orders with ctx.buy/sell."""

    def on_fill(self, ctx: Context, fill: Fill) -> None:
        """Called for each (partial) fill of one of your orders."""

    def on_finish(self, ctx: Context) -> None:
        """Called once at the end."""
