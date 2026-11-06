# Exchange Simulator

A simulated stock exchange for testing trading strategies: users place orders while a
live market runs, and see whether they make a profit or a loss.

The core is a price-time-priority **matching engine** (LMAX Disruptor pipeline,
per-instrument order books, MARKET / LIMIT / IOC / FOK / STOP / STOP_LIMIT, fees, auctions and
circuit breakers) behind a **FIX 4.4** gateway, surrounded by Spring Boot microservices for
instruments, market data, orders and portfolios, a MERN web app and a Python strategy SDK.

![Trade page: live chart, order book with simulated liquidity, and the order ticket](docs/screenshots/trade.png)

| Portfolio | Backtests |
|---|---|
| ![Portfolio: account value, P&L after fees, positions and order history](docs/screenshots/portfolio.png) | ![Backtests: three strategies compared on the same seed](docs/screenshots/backtests.png) |

## Architecture

```
            REST                FIX 4.4 (JPMC)                Kafka "trades.executed"
 user ────────────▶ order-service ─────────────▶ exchange-service ────────────────▶ market-data-service
                     │   ▲                       │ matching engine     │             (price = last trade,
                     │   └── its own reports ────┤ + trade/audit DB    │              open/high/low/volume)
                     ▼                           │                     │ Kafka "book.depth"
              portfolio-service                  │                     ▼ (top 5 levels per side)
                                                 │ FIX 4.4 (SIMBROKER) │
                    market-simulator ◀───────────┴─────────────────────┘
                    21 simulated traders: market makers, noise, momentum,
                    mean-reversion, informed (who know the hidden fair value)

 instrument-service (tradable symbols)   config-service   eureka-service
 infrastructure: Postgres, Redis, Kafka — all local, in Docker
```

| Service | Port | Purpose |
|---|---|---|
| config-service | 8888 | Serves each service's config from `ConfigService/src/main/resources/config-repo/` |
| eureka-service | 8761 | Service discovery (dashboard at http://localhost:8761) |
| instrument-service | 8081 | Tradable instruments |
| exchange-service | 8083 / FIX 9876 | Matching engine + FIX acceptor |
| order-service | 8084 | Order entry (REST → FIX), applies fills to portfolios |
| portfolio-service | 8085 | Cash, positions, P&L |
| market-data-service | 8087 | Prices from real trades (or a random walk with `MARKET_PRICE_SOURCE=mock`) |
| market-simulator | 8090 | Simulated market participants trading over FIX, and the **backtest engine** |
| **web** | **3000** | **The UI** — React app + Express gateway (accounts, live data over WebSocket) |
| mongo | 27017 | UI accounts and chart candles |
| postgres | 5433 on host | One database per service |
| redis / kafka | 6379 / 9092 | Price cache / trade stream |

## Run it locally

**Prerequisites:** Docker Desktop (running), JDK 21+, Maven 3.9+, Python 3 (for the smoke test).

```bash
# 1. build every service jar (Dockerfiles copy the jar from target/)
./build.sh

# 2. start everything
docker compose up -d --build

# 3. check status (all should be "healthy" / "Up" after ~1 minute)
docker compose ps

# 4. open the app, create an account (you get £100,000 of play money) and trade
#    http://localhost:3000

# 5. optional end-to-end checks
python scripts/smoke_test.py       # exchange + order lifecycle (+ trading the live market)
python scripts/web_smoke_test.py   # the web gateway: accounts, market data, trading, leaderboard
```

On Windows run `./build.sh` from Git Bash, or run `mvn package -DskipTests` inside each
service folder.

Stop with `docker compose down` (add `-v` to also wipe the Postgres data).

### Configuration and security

Defaults work out of the box for local use. To override, copy `.env.example` to `.env`
(it is git-ignored) — e.g. `POSTGRES_PASSWORD`, or `POSTGRES_HOST_PORT` if 5433 is taken.
Never put real credentials in the `config-repo` YAML files; they use `${ENV_VAR:default}`
placeholders.

- **Only the web app authenticates users.** The internal services (orders, portfolio, ...) trust
  whoever calls them, so every port in `docker-compose.yml` is published on **127.0.0.1 only**.
  Never expose them to a network; to share the app, set `WEB_BIND=0.0.0.0` (web app only).
- Actuator endpoints are limited to `health` and `info`.
- Set `WEB_JWT_SECRET` (32+ random characters) to keep web sign-ins across restarts; without it
  a random secret is generated at each start.
- The Postgres password defaults to `exchange` for local use — set `POSTGRES_PASSWORD` in `.env`
  for anything else.
- `EXCHANGE_WAIT_STRATEGY`: how the matching thread waits for orders — `blocking` (default, no
  CPU when idle), `yielding`, or `busy-spin` (lowest latency, but pins a CPU core at 100%).

### Database migrations

Each service's schema lives in versioned **Flyway** migrations under
`<service>/src/main/resources/db/migration` (`V1__baseline.sql`, `V2__...`). Hibernate only
*validates* the schema against the entities (`ddl-auto: validate`). To change a table, add the
next `V<n>__what_changed.sql`; it runs automatically on startup. Databases created before Flyway
are baselined at V1 and migrated from there.

### Try it by hand

```bash
# create an instrument
curl -X POST localhost:8081/api/instruments -H 'Content-Type: application/json' \
  -d '{"symbol":"TSLA","name":"Tesla","instrumentType":"STOCK","exchange":"LSE"}'

# create a portfolio and fund it
curl -X POST localhost:8085/api/portfolio -H 'Content-Type: application/json' \
  -d '{"userId":"33333333-3333-3333-3333-333333333333"}'
curl -X POST localhost:8085/api/portfolio/33333333-3333-3333-3333-333333333333/deposit \
  -H 'Content-Type: application/json' -d '{"amount":5000}'

# place an order (ids from the responses above)
curl -X POST localhost:8084/api/orders -H 'Content-Type: application/json' -d '{
  "userId":"33333333-3333-3333-3333-333333333333","portfolioId":"<portfolio id>",
  "instrumentId":"<instrument id>","symbol":"TSLA",
  "orderType":"LIMIT","side":"BUY","price":250,"quantity":2}'

# look at it
curl localhost:8084/api/orders/<order id>
curl localhost:8085/api/portfolio/33333333-3333-3333-3333-333333333333
curl localhost:8087/api/market/price/TSLA
```

## Write and test a strategy (Python)

`sdk/python` is a small Python package: write a `Strategy` once, then **backtest** it on a
private, repeatable copy of the market, or run it **live** on your account.

```python
from exchange_sim import Strategy, run_backtest

class MyStrategy(Strategy):
    symbols = ["AAPL"]
    def on_tick(self, ctx):
        m = ctx.market("AAPL")
        if ctx.position("AAPL") == 0 and m.ask and m.ask < 185:
            ctx.buy("AAPL", 100)

run_backtest(MyStrategy(), ticks=14_400, seed=42)   # one simulated hour, prints a report
```

```bash
cd sdk/python
python -m exchange_sim backtest examples/sma_crossover.py --seed 42
python -m exchange_sim backtest examples/sma_crossover.py --seed 42 --upload --user alice   # show it in the web app
EXCHANGE_PASSWORD=... python -m exchange_sim live examples/sma_crossover.py --user alice --duration 600
```

**How backtests work:** market-simulator builds a private market for each backtest — the real
matching engine (`matching-core`, the same code the live exchange runs) plus the 21 simulated
traders, seeded so the same seed gives the same market. Time only moves when the strategy
answers, so an hour of market runs in seconds. The strategy's account follows the platform's
rules (cash reserved for buys, no short selling). The result has return, max drawdown, Sharpe,
volatility, win rate, an equity curve and buy-and-hold for comparison. Details and the full
API: [sdk/python/README.md](sdk/python/README.md).

REST API behind it (market-simulator, :8090):

| | |
|---|---|
| `POST /api/backtests` `{ticks, warmupTicks, seed, startingCash}` | create; returns the first observation |
| `POST /api/backtests/{id}/step` `{actions:[...], advance:n}` | act now, then advance *n* ticks |
| `GET /api/backtests/{id}/result` | metrics and equity curve |
| `DELETE /api/backtests/{id}` | discard |

## The web app (MERN)

`web/` is a React front end and an Express + Node gateway, with MongoDB for accounts and chart
history. In Docker it is one container on http://localhost:3000.

```
browser ──HTTP──▶ Express gateway ──REST──▶ order / portfolio / instrument / market-data / simulator
   ▲                │   │
   └──WebSocket─────┘   ├── MongoDB: users (bcrypt passwords), closed price candles
     book, trades,      └── Kafka: book.depth + trades.executed  ──▶ live book, tape, candles
     candles
```

| Page | What's on it |
|---|---|
| **Trade** | live price header, candlestick chart (5s / 1m) with volume, order-book ladder (click a price to use it), trade tape, buy/sell ticket with a cost estimate and plain-English help, open orders with cancel, positions |
| **Portfolio** | account value, total / realized / unrealized P&L, cash vs available vs reserved, positions, order history |
| **Backtests** | run a built-in strategy (buy & hold, moving-average crossover, mean reversion) with your own parameters and seed; compare up to 6 runs' return curves and stats side by side; **Re-run** loads a run's settings and seed so you can change one thing; Python SDK results appear here too |
| **Leaderboard** | you vs other players vs the 21 simulated traders, by profit |
| **Market** | each stock's price, spread and volume, the hidden fair value "behind the scenes", news feed, and buttons to fire good or bad news |

- **Accounts:** register with a username and password; you get a portfolio with
  `STARTING_CASH` (£100,000). Sessions are a signed JWT in an httpOnly cookie; login and
  registration are rate-limited. Trading endpoints always act on the signed-in user — the user
  id comes from the session, never from the request.
- **Live data:** the gateway consumes Kafka and pushes the order book, trades and forming
  candles to the browser over one WebSocket (`/ws`), so nothing polls the exchange.

### Developing the UI

```bash
cd web/server && npm install && npm run dev    # gateway on :3000 (expects the Docker stack)
cd web/client && npm install && npm run dev    # Vite on :5173, proxies /api and /ws to :3000
```

Set `WEB_JWT_SECRET` in `.env` for anything beyond local use.

## The simulated market

`market-simulator` connects to the exchange as a second broker and runs 21 traders on
AAPL, MSFT and TSLA (listed automatically on startup). Every tick (250 ms) each one looks at
the public order book and trade prints and decides what to do:

| Trader | Count | Behaviour | Role in the market |
|---|---|---|---|
| Market maker | 3 | keeps a bid and an ask around the price; leans quotes against its inventory and toward one-sided flow, widening when flow is one-sided | liquidity, the bid-ask spread |
| Noise | 10 | small random orders, some at market | everyday volume |
| Momentum | 3 | buys when the short-term average rises above the long-term one | trends, overshoots |
| Mean reversion | 3 | fades large moves away from the average | dampens overshoots |
| Informed | 2 | trades whenever the price is far from the hidden **fair value** | price discovery |

Each instrument's fair value follows a random walk with occasional **news jumps**. Only the
informed traders see it; everyone else only sees prices, so the price has to *discover* the
new value through trading — after a +3% news jump it typically converges within 1–2 minutes.
Market data has no random generator any more: the price is the last trade.

Your orders through order-service trade against these participants like any other order.

```bash
curl localhost:8090/api/simulator/status       # fair value vs price, spreads, news, order counts
curl localhost:8090/api/simulator/agents       # every trader's positions and P&L, best first
curl -X POST localhost:8090/api/simulator/news -H 'Content-Type: application/json' \
     -d '{"symbol":"AAPL","movePct":5}'         # inject news: fair value +5%
curl -X POST localhost:8090/api/simulator/stop  # pause the market (cancels the agents' orders)
curl -X POST localhost:8090/api/simulator/start
```

Tune instruments, volatility, news frequency and trader counts in
`market-simulator/src/main/resources/application.yml`. `SIMULATOR_SEED` makes the agents'
decisions repeatable; `SIMULATOR_AUTO_START=false` starts it paused.

**Exchange behaviour that came with this:** each broker gets reports only for its own
orders, the order book is published to Kafka (`book.depth`, top 5 levels) after every change,
and a broker that disconnects has its resting orders cancelled (cancel-on-disconnect).

## Order lifecycle

```
            place                      fills (each one settles immediately)
  request ─────────▶ EXECUTING ──────────▶ PARTIALLY_FILLED ──────────▶ FILLED
     │  reserve cash         │  │                 │
     │  (BUY) or shares      │  │ DELETE          │ DELETE
     │  (SELL) first         │  ▼                 ▼
     ▼                       │  PENDING_CANCEL ──(exchange confirms)──▶ CANCELLED
  400 if the account         │        └──(too late: already filled)──▶ back to working / FILLED
  can't cover it             └──(rejected, or IOC/MARKET remainder)──▶ FAILED / CANCELLED
```

- **Reservations:** placing a BUY reserves `limit price x quantity` of cash (MARKET: current
  price + 10%), plus the worst-case 0.10% taker fee; a SELL reserves the shares. Reserved funds can't be used by another order or
  withdrawn, so an account can never over-commit. Portfolios show `cashBalance`,
  `reservedCash`, `availableCash`, and per position `reservedQuantity` / `availableQuantity`.
- **Fills** settle one by one as they arrive (cash, shares, average cost, realized P&L).
  Each carries a unique ExecID and duplicates are ignored.
- **When an order finishes** (filled, cancelled, rejected) whatever it still had reserved is
  released — e.g. the unused cash when a limit buy fills at a better price.
- **No short selling** yet: you can only sell shares you hold.
- **Reliable settlement:** a fill is recorded first, then settled in portfolio-service. If
  portfolio-service is unavailable, the fill stays *unsettled* and a background job retries
  every 5 s until it succeeds. Every money operation carries an `Idempotency-Key` (the
  execution id, or `release:<order id>`), so a retry can never apply twice.
- **Reconnects:** the exchange cancels a broker's resting orders when its FIX session drops,
  and has no orders at all after a restart. When order-service (re)connects it cancels the
  orders it had working before, with the reason shown on the order, and returns their reserved
  cash / shares. Orders placed after the reconnect are untouched.

## Market rules and fees

### Trading phases: auctions and circuit breakers

Each instrument is in one of three phases, shown on the Trade page (with a countdown and the
indicative auction price) and in every depth update:

| Phase | What happens |
|---|---|
| **Opening auction** (30 s from an instrument's first order) | LIMIT orders are collected without trading, even when they cross. When it ends, everything that can trade does, at **one price**: the one that trades the most shares; if several do, the one leaving the smallest buy/sell imbalance; then the one closest to the last trade; then the lower. MARKET, IOC and FOK orders are refused with the time left. This is why the simulated market now starts from a full, fair book. |
| **Continuous** | Normal trading: each order is matched as it arrives. |
| **Halted** (circuit breaker) | If trades within 60 s span 5% or more (high vs low), the instrument halts for 2 minutes. Orders are collected as in an auction and it reopens with one, at one price. The reason is shown, e.g. "price moved 5.1% within 60 s, 195 to 205". |

Auction trades charge both sides the maker fee (nobody took liquidity). Auctions end on the
matching thread via a timer event every 250 ms, in sequence with orders. Backtests run the same
phases on simulated time (the 60 s default warm-up covers the opening auction). In an auction
only the simulated market makers quote; the other traders wait for continuous trading.
Settings: `OPENING_AUCTION_SECONDS` (0 = none), `BREAKER_MOVE` (0 = no circuit breaker),
`BREAKER_WINDOW_SECONDS`, `HALT_SECONDS`.

### Order types

| Type | What it does |
|---|---|
| **MARKET** | Trades now at the best prices (within the 5% MARKET protection); the rest is cancelled. |
| **LIMIT** | Trades at your price or better. Time in force: **GTC** (default: the rest waits in the book), **IOC** (trade what you can now, cancel the rest), **FOK** (all of it now, or nothing). |
| **STOP** | Waits, hidden, until a trade reaches the stop price (a BUY at or above it, a SELL at or below), then becomes a MARKET order. A SELL stop is a stop-loss. |
| **STOP_LIMIT** | The same trigger, then becomes a LIMIT order at your limit price. |

Stops never show in the book, are checked against the price band only when they fire, wait
through auctions and halts (the reopening price can set them off), and fire oldest first — one
stop's trades can set off the next. A stop already past the last trade fires on arrival.
FIX: `OrdType` 3 / 4 with `StopPx` (tag 99); IOC / FOK as `TimeInForce` (tag 59).
REST (`POST /api/orders` on the web gateway or order-service): `type`, `price`, `stopPrice`,
`timeInForce`. SDK: `ctx.sell("AAPL", 10, stop=180)`, `ctx.buy("AAPL", 5, price=190, fok=True)`.

### Order rules and fees

The matching engine (matching-core) applies the market's rules itself, so the live exchange
and backtests always follow exactly the same ones. Rejected orders show the reason on the order.

| Rule | Default | What happens |
|---|---|---|
| **Fees** | maker 0.02%, taker 0.10% of the fill's value | An order that rests in the book and is traded against (maker) pays less than the order that trades immediately (taker). Charged on every fill, sent with the fill (FIX `Commission`, tag 12), paid from cash and booked against realized P&L. Shown per order, as "fees paid" on the portfolio and in every backtest. |
| **Tick size** | 0.01 | Prices must be whole pennies; e.g. 189.355 is rejected. |
| **Lot size** | 1 share | Quantities must be whole lots. |
| **Price band** | ±10% from the last trade | A limit price further away is rejected as a likely typo. No band before an instrument's first trade. |
| **MARKET protection** | 5% | A MARKET order never fills more than 5% beyond the last trade (the best opposite price if there's been no trade yet); the rest is cancelled. This also guarantees a MARKET buy never costs more than the cash reserved for it. |

Change them with environment variables (exchange `exchange.rules.*` in the config repo):
`MAKER_FEE_RATE`, `TAKER_FEE_RATE` (also used by order-service for reservations), `TICK_SIZE`,
`LOT_SIZE`, `PRICE_BAND`, `MARKET_PROTECTION`; set a size, band or protection to `0` to switch it
off. Backtests use the defaults; `"fees": false` when creating one (SDK: `fees=False`, CLI:
`--no-fees`) runs without fees for comparison. Backtests saved before fees existed are marked
**before fees** on the Backtests page.

## Tests

```bash
cd ExchangeService && mvn test                                   # FIX routing, cancel-on-disconnect
cd portfolio-service && mvn test -Dtest=PortfolioServiceImplTest  # reservations, settlement, P&L
cd order-service && mvn test -Dtest=OrderSettlementServiceTest    # order lifecycle
cd matching-core && mvn install                                  # matching engine (install first)
cd market-simulator && mvn test                                  # simulated traders, backtest engine
cd sdk/python && python -m unittest discover -s tests            # strategy SDK
cd web/server && npm test                                        # gateway: candles, validation, live hub
cd web/client && npm test                                        # UI: order-book maths, formatting
python scripts/smoke_test.py                                     # end to end, needs the stack running
```

End to end, on **fresh databases** in an isolated Docker project (what CI runs on every push;
stop your normal stack first — your data volumes aren't touched):

```bash
./scripts/e2e.sh          # build, start, wait for the market, run both smoke suites, tear down
KEEP=1 ./scripts/e2e.sh   # ...and leave the test stack running to poke at
```

The unit tests need no infrastructure. (The default `*ApplicationTests` context-load tests
expect a running database.)

## Troubleshooting

- **`500` from order-service right after startup** — it resolves other services through
  Eureka and its cache refreshes every ~30s. Wait a moment and retry (the smoke test
  retries automatically).
- **Port already in use** — something else is on that port (commonly a local Postgres on
  5432, which is why the container is mapped to 5433).
- **Logs** — `docker compose logs -f <service>`, e.g. `docker compose logs -f exchange-service`.

## Known gaps / roadmap

- No self-trade prevention.
- Simulated traders have no cash limits (only position limits) — they are "the rest of the
  market". Right after big news, market makers can hit their limits and one side of the book
  briefly empties.
- Backtests talk to the server once per decision over HTTP; a persistent connection would make
  strategies that decide every tick several times faster.
- Live strategies poll market data and their account (no streaming in the SDK yet), and see
  each order's fills aggregated between polls.
- Order books are in memory only — they are empty after an exchange-service restart.
- Next: Phase 4 (fees and order rules, circuit breakers and auctions, STOP orders), then v1.0.0 —
  see [CHANGELOG.md](CHANGELOG.md).

## Versioning

Versions are `MAJOR.MINOR.PATCH`: MAJOR for big functionality / milestones, MINOR for new
features, PATCH for bug fixes and small changes. The current version is in [`VERSION`](VERSION),
every release is a git tag `vX.Y.Z` on `main`, and [CHANGELOG.md](CHANGELOG.md) lists what each
one changed. A release bumps `VERSION`, `web/server` and `web/client` `package.json`, and the
SDK's `pyproject.toml` / `__version__` together. (The Maven modules stay at `0.0.1-SNAPSHOT`.)

## License

[MIT](LICENSE). Third-party components keep their own licences; see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the required acknowledgements (QuickFIX/J,
TradingView Lightweight Charts™, which the web app also shows in its footer). The market,
prices and money are simulated: nothing here is investment advice.
