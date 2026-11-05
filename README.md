# Exchange Simulator

A simulated stock exchange for testing trading strategies: users place orders while a
live market runs, and see whether they make a profit or a loss.

The core is a price-time-priority **matching engine** (LMAX Disruptor pipeline,
per-instrument order books, LIMIT / MARKET / IOC / FOK) behind a **FIX 4.4** gateway,
surrounded by Spring Boot microservices for instruments, market data, orders and portfolios.

## Architecture

```
            REST                     FIX 4.4                 Kafka "trades.executed"
 client ──────────▶ order-service ─────────────▶ exchange-service ────────────────▶ market-data-service
                     │   ▲   (NewOrderSingle)   │ matching engine                    │ prices (Redis +
                     │   └── ExecutionReports ──┘ + trade/audit DB                   │ history in Postgres)
                     ▼
              portfolio-service (cash, positions, P&L)      instrument-service (tradable symbols)

 config-service (central config)   eureka-service (service discovery)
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
| market-data-service | 8087 | Prices (mock generator + real trades from Kafka) |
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

# 4. end-to-end check: creates an instrument + 2 traders, crosses a buy and a sell,
#    verifies both fill and portfolios update
python scripts/smoke_test.py
```

On Windows run `./build.sh` from Git Bash, or run `mvn package -DskipTests` inside each
service folder.

Stop with `docker compose down` (add `-v` to also wipe the Postgres data).

### Configuration

Defaults work out of the box for local use. To override, copy `.env.example` to `.env`
(it is git-ignored) — e.g. `POSTGRES_PASSWORD`, or `POSTGRES_HOST_PORT` if 5433 is taken.
Never put real credentials in the `config-repo` YAML files; they use `${ENV_VAR:default}`
placeholders.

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
  price + 10%); a SELL reserves the shares. Reserved funds can't be used by another order or
  withdrawn, so an account can never over-commit. Portfolios show `cashBalance`,
  `reservedCash`, `availableCash`, and per position `reservedQuantity` / `availableQuantity`.
- **Fills** settle one by one as they arrive (cash, shares, average cost, realized P&L).
  Each carries a unique ExecID and duplicates are ignored.
- **When an order finishes** (filled, cancelled, rejected) whatever it still had reserved is
  released — e.g. the unused cash when a limit buy fills at a better price.
- **No short selling** yet: you can only sell shares you hold.

## Tests

```bash
cd ExchangeService && mvn test                                   # matching engine
cd portfolio-service && mvn test -Dtest=PortfolioServiceImplTest  # reservations, settlement, P&L
cd order-service && mvn test -Dtest=OrderSettlementServiceTest    # order lifecycle
python scripts/smoke_test.py                                     # end to end, needs the stack running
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

- STOP / STOP_LIMIT orders are not implemented in the engine yet.
- order-service only exposes LIMIT and MARKET; IOC / FOK exist in the engine but aren't
  offered through the REST API yet.
- A MARKET buy that moves more than 10% beyond the current price can cost more than was
  reserved (needs exchange-side price protection).
- Schema changes rely on `ddl-auto: update` plus a small fix-up (`SchemaFixups`); move to
  Flyway migrations.
- If portfolio-service is down when a fill arrives, that fill is logged but not retried.
- No self-trade prevention; all orders share one FIX session (single "broker").
- Order books are in memory only — they are empty after an exchange-service restart.
- Next: a deterministic simulation harness (simulated clock, market-maker/noise agents,
  strategy API, P&L report) and a MERN web UI for placing orders and watching P&L live.
