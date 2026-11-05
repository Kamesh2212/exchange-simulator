"""Plain-text backtest report."""
from __future__ import annotations

from typing import Any, Dict, List, Optional

BARS = "▁▂▃▄▅▆▇█"


def sparkline(values: List[float], width: int = 60) -> str:
    """Tiny text chart of a series, e.g. the equity curve."""
    if not values:
        return ""
    if len(values) > width:
        step = len(values) / width
        values = [values[int(i * step)] for i in range(width)]
    lo, hi = min(values), max(values)
    if hi - lo < 1e-9:
        return BARS[3] * len(values)
    top = len(BARS) - 1
    return "".join(BARS[min(top, int((v - lo) / (hi - lo) * top + 0.5))] for v in values)


def _money(v: Optional[float]) -> str:
    return "—" if v is None else f"{v:,.2f}"


def _signed(v: Optional[float], suffix: str = "") -> str:
    return "—" if v is None else f"{v:+,.2f}{suffix}"


def _num(v: Optional[float], suffix: str = "") -> str:
    return "—" if v is None else f"{v:.2f}{suffix}"


def _fees(v: Optional[float]) -> str:
    # results from before the exchange charged fees have no figure
    return "none (pre-fees)" if v is None else f"{v:,.2f}"


def format_report(m: Dict[str, Any], seed: Optional[int] = None) -> str:
    curve = [p["equity"] for p in m.get("equityCurve", [])]
    buy_hold = m.get("buyAndHoldReturnPct") or {}
    win = m.get("winRatePct")
    sells = (m.get("winningSells") or 0) + (m.get("losingSells") or 0)

    sharpe = _num(m.get("sharpe"))
    vol = _num(m.get("annualVolatilityPct"), "%")
    win_rate = "—" if win is None else f"{win:.0f}%"
    bh = "   ".join(f"{s} {v:+.2f}%" for s, v in buy_hold.items()) or "—"

    lines = [
        "",
        f"Backtest  ·  seed {seed}  ·  {m['ticks']:,} ticks ({m['simulatedMinutes']:.0f} simulated minutes)",
        "─" * 64,
        f"  Final equity      {_money(m['finalEquity']):>14}   (started {_money(m['startingCash'])})",
        f"  Total P&L         {_signed(m['totalPnl']):>14}   {_signed(m['totalReturnPct'], '%')}",
        f"    realized        {_signed(m['realizedPnl']):>14}",
        f"    unrealized      {_signed(m['unrealizedPnl']):>14}",
        f"  Fees paid         {_fees(m.get('feesPaid')):>14}",
        f"  Max drawdown      {_num(m['maxDrawdownPct'], '%'):>14}",
        f"  Sharpe (ann.)     {sharpe:>14}",
        f"  Volatility (ann.) {vol:>14}",
        f"  Fills             {m['fills']:>14,}",
        f"  Win rate          {win_rate:>14}   ({sells} closing sells)",
        f"  Buy & hold        {bh}",
        "",
        f"  Equity  {sparkline(curve)}",
        "",
    ]
    return "\n".join(lines)
