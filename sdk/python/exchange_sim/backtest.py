"""Run a Strategy against a private, repeatable copy of the market (market-simulator)."""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional

from ._http import Http
from .report import format_report
from .strategy import Context, Fill, Market, Order, Strategy

DEFAULT_URL = "http://localhost:8090"


WEB_URL = "http://localhost:3000"


@dataclass
class BacktestResult:
    seed: int
    metrics: Dict[str, Any]
    fills: List[Fill] = field(default_factory=list)
    logs: List[str] = field(default_factory=list)
    name: str = "Strategy"

    def report(self) -> str:
        return format_report(self.metrics, seed=self.seed)

    def upload(self, username: str, password: str, name: Optional[str] = None,
               url: str = WEB_URL, http: Optional[Http] = None) -> Dict[str, Any]:
        """Save this result to your account so it appears on the web app's Backtests page."""
        http = http or Http(url)
        http.post("/api/auth/login", {"username": username, "password": password})
        return http.post("/api/backtests/results", {
            "name": (name or self.name)[:60], "seed": self.seed,
            "metrics": self.metrics, "logs": self.logs[-50:]})

    def __getattr__(self, name: str) -> Any:
        # result.total_return_pct, result.sharpe, ... read from metrics (camelCase on the wire)
        camel = "".join(w if i == 0 else w.capitalize() for i, w in enumerate(name.split("_")))
        if camel in self.metrics:
            return self.metrics[camel]
        raise AttributeError(name)


def run_backtest(strategy: Strategy, ticks: int = 14_400, seed: Optional[int] = None,
                 warmup_ticks: int = 240, starting_cash: float = 100_000,
                 url: str = DEFAULT_URL, http: Optional[Http] = None, quiet: bool = False,
                 fees: bool = True) -> BacktestResult:
    """
    Backtest ``strategy`` for ``ticks`` market ticks (1 tick = 0.25 simulated seconds,
    so the default 14,400 is one simulated hour). The same ``seed`` reproduces the same
    market, so changes to your strategy can be compared fairly.

    Fills pay the exchange's fees (0.02% for resting orders, 0.10% for orders that trade
    immediately), as live trading does. ``fees=False`` runs without them, for comparison.
    """
    http = http or Http(url)
    created = http.post("/api/backtests", {
        "ticks": ticks, "warmupTicks": warmup_ticks, "seed": seed, "startingCash": starting_cash,
        "fees": fees})
    bt_id, seed = created["id"], created["seed"]
    ctx = Context()
    fills: List[Fill] = []
    every = max(1, int(getattr(strategy, "every", 4)))

    try:
        _apply(ctx, created["observation"])
        strategy.on_start(ctx)
        while True:
            ctx._record_prices()
            strategy.on_tick(ctx)
            orders, cancels = ctx._take_actions()
            # cancels first, so a cancel-and-replace frees its reservation before the new order
            actions = [{"op": "CANCEL", "orderId": c} for c in cancels] + [_action(o) for o in orders]
            first_order = len(cancels)

            obs = http.post(f"/api/backtests/{bt_id}/step", {"actions": actions, "advance": every})

            for p in obs["placed"]:
                i = p["index"] - first_order
                if 0 <= i < len(orders):
                    orders[i].id = p["orderId"]
            for r in obs["rejected"]:
                i = r["index"] - first_order
                if 0 <= i < len(orders):
                    orders[i].rejected = r["reason"]
                ctx.log(f"rejected: {r['reason']}")
            _apply(ctx, obs)
            for f in obs["fills"]:
                fill = Fill(f["orderId"], f["symbol"], f["side"], f["quantity"], f["price"],
                            f.get("fee", 0.0))
                fills.append(fill)
                strategy.on_fill(ctx, fill)
            if obs["done"]:
                break
        strategy.on_finish(ctx)
        metrics = http.get(f"/api/backtests/{bt_id}/result")
    finally:
        try:
            http.delete(f"/api/backtests/{bt_id}")
        except Exception:
            pass

    result = BacktestResult(seed=seed, metrics=metrics, fills=fills, logs=ctx._logs,
                            name=type(strategy).__name__)
    if not quiet:
        print(result.report())
    return result


def _action(o: Order) -> Dict[str, Any]:
    a: Dict[str, Any] = {"op": o.side, "symbol": o.symbol, "type": o.type, "quantity": o.quantity}
    if o.price is not None:
        a["price"] = o.price
    if o.stop is not None:
        a["stopPrice"] = o.stop
    return a


def _apply(ctx: Context, obs: Dict[str, Any]) -> None:
    """Copy an observation from the server into the Context."""
    ctx.tick = obs["tick"]
    ctx.time = obs["timeSeconds"]
    acct = obs["account"]
    ctx.cash = acct["cash"]
    ctx.available_cash = acct["availableCash"]
    ctx.equity = acct["equity"]
    ctx.realized_pnl = acct["realizedPnl"]
    ctx.fees_paid = acct.get("feesPaid", 0.0)
    ctx._positions = {s: p["quantity"] for s, p in acct["positions"].items()}
    ctx._avg_cost = {s: p["averageCost"] for s, p in acct["positions"].items()}
    ctx._markets = {
        s: Market(s, m.get("bid"), m.get("ask"), m.get("last"), m.get("bids") or [], m.get("asks") or [],
                  m.get("phase") or "CONTINUOUS")
        for s, m in obs["markets"].items()
    }
    ctx.open_orders = [
        Order(symbol=o["symbol"], side=o["side"], type=o["type"], quantity=o["quantity"],
              price=o.get("price"), id=o["orderId"], remaining=o["remaining"])
        for o in obs["openOrders"]
    ]
