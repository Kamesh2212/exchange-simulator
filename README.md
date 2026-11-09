# Exchange Simulator

A simulated stock exchange for learning to trade and testing trading strategies. Place orders
while a live market of simulated traders runs around you and see whether you make a profit or a
loss — or backtest a strategy on a private, repeatable copy of the market.

It's a full exchange, not a toy order book: a FIX 4.4 exchange around an LMAX Disruptor matching
engine, with fees, price rules, opening auctions, circuit breakers and stop orders, Spring Boot
services for orders and portfolios, a web app and a Python strategy SDK.

![Trade page: live chart, order book with simulated liquidity, and the order ticket](docs/screenshots/trade.png)

| Portfolio | Backtests |
|---|---|
| ![Portfolio: account value, P&L after fees, positions and order history](docs/screenshots/portfolio.png) | ![Backtests: three strategies compared on the same seed](docs/screenshots/backtests.png) |

## What you can do

**Trade a live market**
- Trade AAPL, MSFT and TSLA against 21 simulated traders — market makers, noise traders, trend
  followers, mean-reversion traders and informed traders who know each stock's hidden fair value.
- Live candlestick chart, order book and trade tape, updated as they happen.
- Order types: **market**, **limit** (good-till-cancelled, immediate-or-cancel, fill-or-kill),
  **stop** and **stop-limit** — with a plain-language preview and the expected fee before you send.
- Fire good or bad news at a stock and watch the market discover the new price.

**Like a real exchange**
- Maker / taker fees, penny ticks, whole-share lots, a ±10% price band and MARKET order protection.
- An opening auction for each stock, and circuit breakers that halt a stock after a sharp move and
  reopen it with an auction.
- Your account can't overspend: orders reserve their cash or shares, every fill settles at once,
  and your P&L is after fees.

**Test strategies**
- Run built-in strategies on the Backtests page, or write your own in Python with the SDK.
- Backtests use the same matching engine, rules and simulated traders as the live market, and the
  same seed always gives the same market — so you can change one thing and compare fairly.
- Return, drawdown, Sharpe, win rate, fees and buy-and-hold comparison for every run; compare up
  to six side by side.

**Compete**
- A leaderboard of you against other players and the simulated traders.

## Quick start

**You need:** Docker (Docker Desktop on Windows / macOS), JDK 21+ and Maven 3.9+.

```bash
./build.sh                       # build every service (on Windows: from Git Bash)
docker compose up -d --build     # start everything
```

Open **http://localhost:3000**, create an account and start trading with £100,000 of play money.
It takes about a minute for every service to be ready, and each stock opens with a 30-second
auction.

Stop with `docker compose down` (add `-v` to also delete all data).

## Using the app

| Page | What's on it |
|---|---|
| **Trade** | price and day's stats, candlestick chart (5 s / 1 min), the order book (click a price to use it), recent trades, the order ticket, your open orders, positions and history. A banner shows when a stock is in an auction or halted. |
| **Portfolio** | account value, total / realized / unrealized P&L (after fees), cash vs available vs reserved, positions, every order with its fills and fees |
| **Backtests** | run buy & hold, moving-average crossover or mean reversion with your own parameters and seed; compare return curves and stats; re-run with one thing changed |
| **Leaderboard** | everyone ranked by profit |
| **Market** | each stock's price, spread, volume and hidden fair value, the news feed, and buttons to fire news |

How orders, fees, auctions and halts work in detail: **[Trading guide](docs/TRADING.md)**.

## Write a strategy in Python

```python
from exchange_sim import Strategy, run_backtest

class BuyTheDip(Strategy):
    symbols = ["AAPL"]

    def on_tick(self, ctx):
        m = ctx.market("AAPL")
        if ctx.position("AAPL") == 0 and m.ask and m.ask < 185:
            ctx.buy("AAPL", 100)
            ctx.sell("AAPL", 100, stop=180)      # with a stop-loss

run_backtest(BuyTheDip(), ticks=14_400, seed=42)   # one simulated hour; prints a report
```

```bash
cd sdk/python
python -m exchange_sim backtest examples/sma_crossover.py --seed 42
python -m exchange_sim backtest examples/sma_crossover.py --seed 42 --upload --user alice   # show it in the web app
EXCHANGE_PASSWORD=... python -m exchange_sim live examples/sma_crossover.py --user alice --duration 600
```

The SDK needs only the Python standard library. Full guide: [sdk/python/README.md](sdk/python/README.md).

## Configuration

The defaults work for local use. To change them, copy `.env.example` to `.env` (never commit it).

| Setting | Default | |
|---|---|---|
| `WEB_JWT_SECRET` | random per start | 32+ random characters keep users signed in across restarts |
| `STARTING_CASH` | 100000 | play money for new accounts |
| `POSTGRES_PASSWORD` | `exchange` | change it for anything beyond your own machine |
| `WEB_BIND` | 127.0.0.1 | `0.0.0.0` makes the web app reachable from your network |
| `OPENING_AUCTION_SECONDS`, `HALT_SECONDS`, `BREAKER_MOVE` | 30, 120, 0.05 | trading phases ([trading guide](docs/TRADING.md#settings)) |

Only the web app has logins. The internal services are reachable from your own machine only and
must never be exposed to a network — see [Security model](ARCHITECTURE.md#security-model).

## Troubleshooting

- **A `500` right after starting** — services find each other through a registry that refreshes
  every ~30 seconds. Wait a moment and retry.
- **A market order is refused or rejected** — the stock is in its opening auction or halted (the
  Trade page shows a banner with a countdown); use a limit order or wait for trading to resume.
- **Signed out after a restart** — set `WEB_JWT_SECRET` in `.env`.
- **Port already in use** — something else is on that port; Postgres is mapped to 5433 on your
  machine to avoid a local Postgres on 5432.
- **Logs** — `docker compose logs -f <service>`, e.g. `docker compose logs -f exchange-service`.

## Known limitations

- No short selling or margin: you can only sell shares you hold.
- Orders are good-till-cancelled at most: no day orders, expiry times or order amendments
  (cancel and place a new order instead).
- Trading runs around the clock — there are no market hours or closing auction.
- No self-trade prevention.
- Order books are kept in memory: restarting the exchange empties them, and working orders are
  cancelled (with the reason shown on each).
- One exchange instance; no high availability.
- The simulated traders have position limits but no cash limits (they stand in for "the rest of
  the market"), and don't use stop orders.
- SDK: backtests make one HTTP call per decision (strategies that decide every tick are slower),
  and live strategies poll rather than stream.
- On a brand-new Kafka, the exchange can pause up to half a second per book update until the
  topics exist (start-up only).

## Documentation

| | |
|---|---|
| [docs/TRADING.md](docs/TRADING.md) | order types, fees, rules, auctions and halts, your account, backtest metrics |
| [ARCHITECTURE.md](ARCHITECTURE.md) | services, how orders and prices flow, the matching engine, settlement, the simulated market, backtests, web app, data stores, security |
| [docs/DEPLOY.md](docs/DEPLOY.md) | running it on a public server with HTTPS |
| [CONTRIBUTING.md](CONTRIBUTING.md) | setting up, tests, making changes, versioning, code ground rules |
| [sdk/python/README.md](sdk/python/README.md) | the Python strategy SDK |
| [CHANGELOG.md](CHANGELOG.md) | what changed in each version |

## License

[MIT](LICENSE). Third-party components keep their own licences; see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the required acknowledgements. The market,
prices and money are simulated — nothing here is investment advice.
