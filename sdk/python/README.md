# exchange-sim — Python strategy SDK

Write a trading strategy once, then:

- **backtest** it against a private, repeatable copy of the simulated market — an hour of
  market in seconds, the same seed giving the same market every time; or
- run it **live** on the shared market, on your account (your trades appear in the web UI and
  on the leaderboard).

Standard library only, Python 3.9+.

```bash
pip install -e sdk/python          # or just run from this folder
```

## A strategy

```python
from exchange_sim import Strategy, run_backtest

class BuyTheDip(Strategy):
    symbols = ["AAPL"]   # markets to watch / trade
    every = 8            # backtest: decide every 8 ticks (1 tick = 0.25 simulated seconds)

    def on_tick(self, ctx):
        prices = ctx.history("AAPL", 100)          # recent prices, oldest first
        if len(prices) < 100 or ctx.open_orders:
            return
        avg = sum(prices) / len(prices)
        if ctx.position("AAPL") == 0 and prices[-1] < avg * 0.995:
            ctx.buy("AAPL", 100)                     # market order
        elif ctx.position("AAPL") > 0 and prices[-1] > avg:
            ctx.sell("AAPL", ctx.position("AAPL"))

    def on_fill(self, ctx, fill):
        ctx.log(f"{fill.side} {fill.quantity:.0f} @ {fill.price:.2f}")

result = run_backtest(BuyTheDip(), ticks=14_400, seed=42)   # one simulated hour
print(result.total_return_pct, result.max_drawdown_pct, result.sharpe)
```

Save a result to your account so it shows on the web app's **Backtests** page (with charts
and side-by-side comparison):

```python
result.upload("alice", password)      # or: python -m exchange_sim backtest file.py --upload --user alice
```

Or from the command line (the file must contain one `Strategy` subclass):

```bash
python -m exchange_sim backtest examples/sma_crossover.py --seed 42 --ticks 14400
EXCHANGE_PASSWORD=... python -m exchange_sim live examples/sma_crossover.py --user alice --duration 600
```

## What a strategy can use

| | |
|---|---|
| `ctx.market(sym)` | `.bid`, `.ask`, `.last`, `.mid`, `.spread`, `.price`, `.bids` / `.asks` (top 5 `[price, qty]`) |
| `ctx.history(sym, n)` | last *n* prices (one per `on_tick`), for indicators |
| `ctx.position(sym)`, `ctx.average_cost(sym)` | shares held, average price paid |
| `ctx.cash`, `ctx.available_cash`, `ctx.equity`, `ctx.realized_pnl` | account |
| `ctx.open_orders` | your working orders (`.id`, `.side`, `.price`, `.remaining`) |
| `ctx.buy(sym, qty)` / `ctx.sell(...)` | market order |
| `ctx.buy(sym, qty, price=p)` | limit order (rests in the book until filled or cancelled) |
| `ctx.buy(sym, qty, price=p, ioc=True)` | fill what you can at `p` or better now, cancel the rest |
| `ctx.cancel(order)`, `ctx.cancel_all(sym)` | cancel working orders |
| `ctx.tick`, `ctx.time`, `ctx.log(msg)` | clock and logging |

Callbacks: `on_start`, `on_tick`, `on_fill`, `on_finish`.

**Account rules are the platform's:** a buy reserves its cash (market buys: price + 10%), a
sell needs shares you own (no short selling), and anything unused is released when the order
ends. Rejected orders get `order.rejected` set and a line in `ctx.log`.

## The report

```
Backtest  ·  seed 42  ·  14,400 ticks (60 simulated minutes)
────────────────────────────────────────────────────────────────
  Final equity           99,687.07   (started 100,000.00)
  Total P&L                -312.93   -0.31%
  Max drawdown               1.18%
  Sharpe (ann.)             -13.00
  Win rate                     55%   (29 closing sells)
  Buy & hold        AAPL -3.46%   MSFT +4.78%   TSLA -9.50%
  Equity  ▅▅▅▅▅▅▅▅▅▅▅▅▅▇▆▆▆▆▆▆▆▆▄▅▄▆▆▆▆▆▆▆▆██████▅▆▅▄▃▅▅▅▅▄▁▁▂▃▃▃▃▃▃▃▃
```

- **Sharpe / volatility** are from per-minute returns annualised (252 days x 390 minutes).
  Short runs give extreme values — compare strategies on runs of the same length and seed.
- **Win rate** = share of selling fills that realised a profit.
- **Buy & hold** is measured in the same run's market. Your orders move the market slightly
  (the simulated traders react to them), so the same seed can show slightly different
  buy-and-hold numbers for different strategies — that is market impact, not noise.

## Examples

| File | Idea |
|---|---|
| `examples/buy_and_hold.py` | the baseline to beat |
| `examples/sma_crossover.py` | trend following on moving averages |
| `examples/mean_reversion.py` | buy 2 standard deviations below the mean, sell at the mean |
| `examples/market_maker.py` | rest a bid and an ask; shows limit orders and cancels (and why naive market making loses) |

## Tests

```bash
python -m unittest discover -s tests
```
