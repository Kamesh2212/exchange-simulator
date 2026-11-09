# Architecture

How the Exchange Simulator is put together: the services, how an order and a price travel
through them, and the design decisions behind the matching engine, settlement, the simulated
market, backtests and the web app. For *what* the rules of the market are, see
[docs/TRADING.md](docs/TRADING.md); for working on the code, [CONTRIBUTING.md](CONTRIBUTING.md).

- [System overview](#system-overview)
- [Services](#services)
- [How an order travels](#how-an-order-travels)
- [How prices travel](#how-prices-travel)
- [The matching engine](#the-matching-engine)
- [Exchange service](#exchange-service)
- [Orders and settlement](#orders-and-settlement)
- [The simulated market](#the-simulated-market)
- [Backtests](#backtests)
- [Web app](#web-app)
- [Python SDK](#python-sdk)
- [Data stores and migrations](#data-stores-and-migrations)
- [Security model](#security-model)
- [Repository layout](#repository-layout)

## System overview

```
                       REST                  FIX 4.4 (JPMC)                Kafka "trades.executed"
 browser ──▶ web (Express, :3000) ──▶ order-service ──────────▶ exchange-service ───────────────▶ market-data-service
   ▲   ▲        │  accounts (Mongo)     │  ▲  its own reports      │ matching-core engine     │       price = last trade
   │   │        │  backtest runs        │  └────────────────────── │ + trades/audit (Postgres)│       Redis + Postgres
   │   └─WS─────┤  candles (Mongo)      ▼                          │                          │ Kafka "book.depth"
   │  live book,│                  portfolio-service               │ FIX 4.4 (SIMBROKER)      ▼ (top 5 levels + phase)
   │  trades,   │                  (cash, positions, P&L, fees)    ▼
   │  candles   └──REST──▶ market-simulator (:8090): 21 simulated traders + backtest engine
   │                         └─ backtest = in-process exchange (matching-core) + same traders, seeded
 Python SDK (sdk/python) ── backtests: market-simulator REST; live: web gateway REST

 instrument-service (tradable symbols)   config-service   eureka-service
 infrastructure (Docker): Postgres (5 databases), Redis, Kafka (KRaft), MongoDB
```

Everything runs locally with `docker compose`. The Java services find each other through
Eureka and read their settings from config-service.

## Services

| Service | Port | Built with | Responsibility |
|---|---|---|---|
| config-service | 8888 | Spring Boot 4, Spring Cloud Config (native) | Serves each service's settings from `ConfigService/src/main/resources/config-repo/*.yml` |
| eureka-service (`discoveryService/`) | 8761 | Spring Boot 4 | Service discovery |
| instrument-service | 8081 | Spring Boot 4 | Tradable instruments (`GET /api/instruments` returns a page) |
| exchange-service (`ExchangeService/`) | 8083, FIX 9876 | Spring Boot 3.4, LMAX Disruptor 4, QuickFIX/J 2.3 | The exchange: FIX acceptor, matching engine, trade/audit store, Kafka feeds |
| order-service | 8084 | Spring Boot 4, OpenFeign, QuickFIX/J | Order entry (REST → FIX), reservations, settlement |
| portfolio-service | 8085 | Spring Boot 4 | Cash, positions, P&L, fees; idempotent money operations |
| market-data-service | 8087 | Spring Boot 4, Redis, Kafka | Prices from trades (last, open/high/low/volume) |
| market-simulator | 8090 | Spring Boot 3.4, QuickFIX/J, Kafka | 21 simulated traders over FIX; the backtest engine |
| matching-core | — | plain Java 21 library | The matching engine, shared by the exchange and backtests |
| web | 3000 | Node 22, Express 4, React 19 + Vite + TypeScript + Tailwind, lightweight-charts | The UI and the only authenticated entry point |
| postgres / redis / kafka / mongo | 5433 (host) / 6379 / 9092 / 27017 | Docker images | Storage and messaging |

All published ports bind to `127.0.0.1` (see [Security model](#security-model)).

## How an order travels

1. **Browser → web gateway** (`POST /api/orders`). The gateway validates the request and takes
   the user id from the session cookie, never from the body.
2. **Gateway → order-service** (`POST /api/orders`). order-service checks the instrument and
   order fields, then **reserves** in portfolio-service what the order could spend: cash for a
   BUY (limit × quantity, or price + 10% for MARKET / STOP, plus the worst-case taker fee),
   shares for a SELL. If the account can't cover it, the user gets a 400 and nothing else happens.
3. The order is saved (`EXECUTING`), and **only after the transaction commits** it is sent to the
   exchange as a FIX `NewOrderSingle` — otherwise an instant fill could arrive before the order
   row exists.
4. **exchange-service** receives it on its FIX acceptor, validates the fields and puts an event on
   the Disruptor ring buffer. The single matching thread runs it through the engine.
5. The engine's result becomes FIX `ExecutionReport`s: an ack, fills (one for each side of every
   trade, each to the broker that owns the order), a cancel of an IOC / MARKET remainder, or a
   reject with a reason. Trades are stored, streamed to Kafka and the book snapshot is published.
6. **order-service** applies each report: a fill is recorded first (unsettled), then settled in
   portfolio-service (cash, shares, average cost, realized P&L, fee); a cancel or reject returns
   whatever the order still had reserved.
7. The browser polls its orders and portfolio every few seconds and sees the result.

## How prices travel

- Every trade is published to Kafka `trades.executed`. **market-data-service** turns trades into
  the current price and the day's open / high / low / volume (cached in Redis) — the price is
  always the last trade.
- After every change to a book the exchange publishes `book.depth`: the top 5 price levels per
  side, the trading phase (opening auction / continuous / halted), when the phase ends, why the
  instrument is halted, and in an auction the indicative price and volume.
- The **web gateway** consumes both topics, builds 5-second and 1-minute candles (closed candles
  are stored in MongoDB) and pushes book, trades and candles to browsers over one WebSocket
  (`/ws`). Nothing in the browser polls the exchange.
- The **market-simulator** consumes the same feeds: its traders only see what a real participant
  could see.

## The matching engine

`matching-core` is a plain Java library with no I/O, used by the exchange and by backtests, so
both always follow exactly the same rules.

- **Books:** one order book per instrument, price-time priority (a `TreeMap` of price levels, each
  a FIFO queue). Trades execute at the resting (maker) order's price. Each trade carries a fill
  state for both sides (cumulative quantity, leaves quantity, average price, fee), so both get a
  correct execution report.
- **Order types:** LIMIT, MARKET, IOC and FOK; STOP and STOP_LIMIT wait in a hidden per-instrument
  list and are turned into MARKET / LIMIT orders when a trade reaches their stop price (fired
  oldest first; their own trades can fire more).
- **Market rules** (`MarketRules`): fees per fill (maker / taker rate), tick and lot size, a price
  band around the last trade, and a protection limit for orders without a price. Rejections
  carry a human-readable reason.
- **Trading phases** (`SessionRules`): each instrument starts in an opening auction; a circuit
  breaker watches the price range within a time window and halts the instrument, which then
  reopens with an auction. The engine takes an injected clock, and `onTime(now)` ends due
  auctions — that is how the exchange (wall clock) and backtests (simulated clock) share it.
- **Auction uncross** (`Uncross`): the price that trades the most shares; then the smallest
  buy/sell imbalance; then the closest to the last trade; then the lower. Both sides of auction
  trades are resting orders and pay the maker fee.

## Exchange service

- **One matching thread.** FIX messages are turned into events on an LMAX Disruptor ring buffer;
  one consumer applies them in order. Anything that changes a book or the order→session map
  happens on that thread, including:
  - `SESSION_LOGOUT` — a broker disconnected: all its resting orders are cancelled
    (cancel-on-disconnect), in sequence with orders;
  - `TIMER` — published every 250 ms, ends auctions whose time is up.
- **Several brokers.** order-service connects as `JPMC`, the simulator as `SIMBROKER`. The handler
  remembers which session owns each working order, so each side of a trade is reported to its own
  broker.
- **FIX 4.4 fields used:** `OrdType` 1/2/3/4 (MARKET/LIMIT/STOP/STOP_LIMIT), `TimeInForce` (59: GTC,
  IOC, FOK), `Price` (44), `StopPx` (99), `LastQty`/`LastPx`, `CumQty`/`LeavesQty`/`AvgPx`,
  `Commission` (12) with `CommType` absolute, `Text` (58) for reasons — always plain ASCII, because
  a multi-byte character breaks the FIX checksum and the receiver would drop the message.
- **Persistence and feeds** happen off the matching thread: trades and an order audit log are
  written to Postgres asynchronously; Kafka sends never block matching for long.
- **Trade sequence numbers** resume from the database's maximum before the FIX acceptor starts.
- The Disruptor wait strategy is configurable (`EXCHANGE_WAIT_STRATEGY`: `blocking` by default,
  `yielding`, `busy-spin`).

## Orders and settlement

Money must never be lost or counted twice, even when a service is down or a connection drops.

- **Reservations** in portfolio-service: available cash = cash − reserved cash; available shares
  = quantity − reserved quantity. Every change takes a row lock on the portfolio.
- **Record first, then settle.** A fill is stored by order-service (`settled = false`) together
  with the order update, under the order's row lock, and only then sent to portfolio-service. A
  background job (every 5 s) settles anything still unsettled and returns leftover reservations
  that couldn't be returned earlier.
- **Idempotency keys** on every money operation (`Idempotency-Key` header, recorded in the same
  transaction): the execution id for fills, `release:<order id>` for leftovers,
  `reserve:<uuid>` for reservations. A retry can never apply twice.
- **Reconnects.** The exchange forgets a broker's orders when its session drops (and everything
  when it restarts). On every FIX logon order-service cancels the orders it had working from
  before, records the reason on the order, returns their reservations and sends cancels in case
  one survived. A late fill for such an order is still settled — the trade happened.
- **Order statuses:** `EXECUTING`, `PARTIALLY_FILLED`, `PENDING_CANCEL`, `FILLED`, `CANCELLED`,
  `FAILED` (rejected; the reason is on the order).

## The simulated market

`market-simulator` is a second broker on the exchange with 21 traders on AAPL, MSFT and TSLA
(listed automatically on startup). It runs one simulation thread with a 250 ms tick:

1. apply everything that arrived since the last tick (fills, cancels, depth, trades) from an
   inbox fed by the FIX and Kafka threads;
2. move each instrument's hidden **fair value** (a random walk, with occasional news jumps);
3. let every trader act, in shuffled order, each with its own seeded random generator.

| Trader | Count | Behaviour |
|---|---|---|
| Market maker | 3 | Quotes a bid and an ask around the price, plus a second, larger quote 3–6 ticks further out (depth); skews quotes against its inventory (limit 600) and towards one-sided flow, widening when flow is one-sided. The only traders that quote during an auction or halt. |
| Noise | 10 | Small random orders, some at market |
| Momentum | 3 | Buys rising short-term averages, sells falling ones |
| Mean reversion | 3 | Fades moves away from the average |
| Informed | 2 | Knows the fair value; trades when the price is far from it — this is how news gets into the price |

The traders' limit prices stay within 9% of the last trade, inside the exchange's ±10% band, so a
large news move is absorbed in steps rather than frozen. The calibration (flow sensitivity,
inventory limits, cooldowns) is deliberate: too strong a reaction to order flow makes prices run
away from fair value — see CONTRIBUTING before changing it.

## Backtests

A backtest is a **private, in-process copy of the market**: the real matching engine
(`LocalExchange` drives `matching-core` synchronously) plus the same 21 traders, seeded, on a
**simulated clock**. Time only moves when the strategy asks for the next step, so an hour of
market runs in about half a second in-process. The same seed and the same actions always produce
the same market and results.

- The strategy's account (`StrategyAccount`) follows the platform's rules: reservations, fees, no
  short selling.
- Metrics: return, max drawdown, Sharpe and volatility on per-minute returns (annualised with
  252 × 390 minutes), win rate (share of selling fills that made money after fees), fees paid,
  buy-and-hold over the same market, and an equity curve.
- Sessions live in memory (at most 8, idle ones expire after 15 minutes).

REST API (market-simulator, `:8090`):

| Endpoint | |
|---|---|
| `POST /api/backtests` `{ticks, warmupTicks, seed, startingCash, fees}` | create; returns the first observation |
| `POST /api/backtests/{id}/step` `{actions: [...], advance: n}` | act now, then advance *n* ticks. Actions: `{op: BUY/SELL, symbol, type: MARKET/LIMIT/IOC/FOK/STOP/STOP_LIMIT, quantity, price, stopPrice}` or `{op: CANCEL, orderId}` |
| `GET /api/backtests/{id}/result` | metrics and equity curve |
| `DELETE /api/backtests/{id}` | discard |

Simulator control: `GET /api/simulator/status`, `GET /api/simulator/agents`,
`POST /api/simulator/news {symbol, movePct}`, `POST /api/simulator/start` / `stop`.

## Web app

`web/` is one container: an Express gateway that also serves the built React app.

- **Accounts** in MongoDB, passwords hashed with bcrypt; sessions are a signed JWT in an
  httpOnly cookie (`WEB_JWT_SECRET`, random per start if unset); login and registration are
  rate-limited. New accounts get a portfolio with `STARTING_CASH` (£100,000).
- **Gateway API** (`/api`): `auth/register|login|logout|me`, `markets`, `market/:symbol` (quote,
  `book`, `candles`), `portfolio`, `orders` (list, place, cancel), `leaderboard`,
  `simulator/status|news`, `backtests` (`strategies`, run a built-in strategy, upload SDK results,
  list / get / delete — always only the user's own).
- **Live hub:** Kafka → in-memory latest book, recent trades and candles per symbol → WebSocket
  subscribers. On startup the gateway creates the Kafka topics if they're missing and retries
  Kafka in the background; HTTP is served first.
- **Built-in backtest strategies** (buy & hold, moving-average crossover, mean reversion) run in
  the gateway against the backtest API, exactly like an SDK strategy would.
- **Front end:** React 19 + TypeScript + Tailwind; charts by TradingView Lightweight Charts™
  (attribution shown on the charts and in the footer, as its licence requires).

## Python SDK

`sdk/python` (`exchange_sim`, standard library only): a `Strategy` with `on_start`, `on_tick`,
`on_fill`, `on_finish`, and a `Context` for prices, positions and orders. `run_backtest` drives the
backtest API; `run_live` trades the same strategy through the web gateway with a user's account.
See [sdk/python/README.md](sdk/python/README.md).

## Data stores and migrations

| Store | Used by | Holds |
|---|---|---|
| Postgres `exchangedb` | exchange-service | trades (with fees), order audit log |
| Postgres `orderdb` | order-service | orders, executions (fills, fees, settled flag) |
| Postgres `portfoliodb` | portfolio-service | portfolios, positions, processed idempotency keys |
| Postgres `instrumentdb` | instrument-service | instruments |
| Postgres `marketdatadb` | market-data-service | price history |
| Redis | market-data-service | current prices |
| MongoDB | web | users, closed candles, saved backtest runs |

**Flyway owns every Postgres schema**: versioned migrations in
`<service>/src/main/resources/db/migration`; Hibernate only validates (`ddl-auto: validate`).
Databases created before Flyway are baselined at V1. Enum columns have no CHECK constraints —
Hibernate used to add them and adding an enum value then broke every write of it.

## Security model

- **Only the web app authenticates users.** The internal services trust whoever calls them, so
  every port is published on `127.0.0.1` only. `WEB_BIND=0.0.0.0` exposes the web app alone.
- The gateway acts only on the signed-in user's own account and backtests.
- Actuator endpoints are limited to `health` and `info`; unknown URLs return 404.
- On a public server, `docker-compose.prod.yml` adds Caddy for HTTPS as the only thing reachable
  from the internet ([docs/DEPLOY.md](docs/DEPLOY.md)).
- Credentials come from environment variables (`${ENV:default}` placeholders in the config
  repo); `.env` is git-ignored, and CI fails if known secret patterns are committed.

## Repository layout

```
matching-core/        the matching engine library (shared)
ExchangeService/      exchange: FIX acceptor, Disruptor pipeline, persistence, Kafka
order-service/        order entry, reservations, settlement, FIX initiator
portfolio-service/    cash, positions, P&L, fees, idempotency
InstrumentService/    instruments
MarketDataService/    prices from trades
market-simulator/     simulated traders, backtest engine and API
ConfigService/        config server + config-repo/*.yml (every service's settings)
discoveryService/     Eureka
web/server, web/client  gateway and React app
sdk/python/           strategy SDK, examples, tests
scripts/              smoke tests, end-to-end runner
infra/                Postgres init (creates the five databases)
docs/                 trading guide, screenshots
```
