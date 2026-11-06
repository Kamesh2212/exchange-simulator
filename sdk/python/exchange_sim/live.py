"""Run a Strategy live against the running market, through the web gateway, on your account.

Your trades are real orders on the simulated exchange: they show up in the web UI and on the
leaderboard. Market data and account state are polled every ``interval`` seconds.
"""
from __future__ import annotations

import time
from typing import Any, Dict, List, Optional

from ._http import ApiError, Http
from .strategy import Context, Fill, Market, Order, Strategy

DEFAULT_URL = "http://localhost:3000"
WORKING = {"PENDING", "EXECUTING", "PARTIALLY_FILLED", "PENDING_CANCEL"}


def run_live(strategy: Strategy, username: str, password: str, duration: float = 300,
             interval: float = 1.0, url: str = DEFAULT_URL, http: Optional[Http] = None,
             sleep=time.sleep, clock=time.monotonic) -> Context:
    """
    Trade ``strategy`` live for ``duration`` seconds, calling on_tick every ``interval`` seconds.
    """
    http = http or Http(url)
    http.post("/api/auth/login", {"username": username, "password": password})
    ctx = Context()
    filled: Dict[str, float] = {}      # order id -> filled quantity already reported
    start = clock()

    _refresh(http, ctx, strategy.symbols, filled, strategy, report_fills=False)
    print(f"Live: trading {strategy.symbols} as {username} for {duration:.0f}s "
          f"(equity {ctx.equity:,.2f})")
    strategy.on_start(ctx)
    try:
        while clock() - start < duration:
            ctx.time = clock() - start
            ctx._record_prices()
            strategy.on_tick(ctx)
            _send(http, ctx)
            sleep(interval)
            ctx.tick += 1
            _refresh(http, ctx, strategy.symbols, filled, strategy, report_fills=True)
    finally:
        strategy.on_finish(ctx)
        _send(http, ctx)
    print(f"Live: done. Equity {ctx.equity:,.2f}, realized P&L {ctx.realized_pnl:+,.2f}")
    return ctx


def _live_order(o) -> Dict[str, Any]:
    """The web API's shape: IOC / FOK are a time in force on a LIMIT order."""
    tif = o.type if o.type in ("IOC", "FOK") else None
    body: Dict[str, Any] = {"symbol": o.symbol, "side": o.side,
                            "type": "LIMIT" if tif else o.type, "quantity": int(o.quantity)}
    if tif:
        body["timeInForce"] = tif
    if o.price is not None:
        body["price"] = o.price
    if o.stop is not None:
        body["stopPrice"] = o.stop
    return body


def _send(http: Http, ctx: Context) -> None:
    orders, cancels = ctx._take_actions()
    for o in orders:
        body = _live_order(o)
        try:
            o.id = http.post("/api/orders", body)["id"]
        except ApiError as e:
            o.rejected = e.message
            ctx.log(f"rejected: {e.message}")
    for order_id in cancels:
        try:
            http.delete(f"/api/orders/{order_id}")
        except ApiError as e:
            ctx.log(f"cancel failed: {e.message}")


def _refresh(http: Http, ctx: Context, symbols: List[str], filled: Dict[str, float],
             strategy: Strategy, report_fills: bool) -> None:
    for s in symbols:
        book = http.get(f"/api/market/{s}/book")
        depth = book["depth"]
        bids = [[l["price"], l["quantity"]] for l in depth.get("bids", [])]
        asks = [[l["price"], l["quantity"]] for l in depth.get("asks", [])]
        last = book["trades"][0]["price"] if book.get("trades") else None
        ctx._markets[s] = Market(s, bids[0][0] if bids else None, asks[0][0] if asks else None, last, bids, asks,
                                 depth.get("phase") or "CONTINUOUS")

    p = http.get("/api/portfolio")
    ctx.cash = p["cashBalance"]
    ctx.available_cash = p["availableCash"]
    ctx.equity = p["totalPortfolioValue"]
    ctx.realized_pnl = p["realizedPnl"]
    ctx.fees_paid = p.get("feesPaid", 0.0)
    ctx._positions = {x["symbol"]: x["quantity"] for x in p["positions"]}
    ctx._avg_cost = {x["symbol"]: x["averageCost"] for x in p["positions"]}

    orders = http.get("/api/orders")
    ctx.open_orders = [
        Order(symbol=o["symbol"], side=o["side"], type=o["orderType"], quantity=o["quantity"],
              price=o.get("price"), id=o["id"], remaining=o["remainingQuantity"])
        for o in orders if o["status"] in WORKING
    ]
    # the live API reports cumulative fills per order; turn increases into fill events
    for o in orders:
        done = o.get("filledQuantity") or 0
        before = filled.get(o["id"])
        filled[o["id"]] = done
        if report_fills and done > (before or 0):
            strategy.on_fill(ctx, Fill(o["id"], o["symbol"], o["side"], done - (before or 0),
                                       o.get("executedPrice") or 0.0))
