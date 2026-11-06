# Changelog

All notable changes to the Exchange Simulator. Versions follow `MAJOR.MINOR.PATCH`:

- **MAJOR** — big functionality / a milestone (v1.0.0 = Phase 4 complete).
- **MINOR** — new features (each feature PR).
- **PATCH** — bug fixes and small changes.

The current version is in [`VERSION`](VERSION); each release is a git tag `vX.Y.Z` on `main`.

## [Unreleased]

Planned (Phase 4, then v1.0.0):
- **0.8.0** — Phase 4c: STOP / STOP_LIMIT orders, IOC / FOK in the REST API and web app, deeper book at startup.
- **1.0.0** — release: README screenshots, licence, release notes.

## [0.7.0] — 2026-11-06 — Phase 4b: auctions and circuit breakers
### Added
- **Trading phases** per instrument in the matching engine: opening auction, continuous, halted.
- **Opening auction** (30 s from an instrument's first order): LIMIT orders collect without
  trading, then uncross at one price (most volume, then smallest imbalance, then closest to the
  last trade, then lower). MARKET / IOC / FOK are refused with the time left. The simulated
  market now opens from a full book.
- **Circuit breaker**: trades spanning 5% within 60 s halt the instrument for 2 minutes; it
  reopens with an auction. The halt reason is reported.
- Auction trades: both sides are reported to their own brokers and pay the maker fee.
- The exchange ends auctions on the matching thread with a 250 ms TIMER event.
- `book.depth` carries `phase`, `phaseEndsAt`, `phaseReason`, `indicativePrice`, `indicativeVolume`.
- Web app: a phase banner on the Trade page (countdown, reason, indicative price) and MARKET
  orders disabled while an instrument is in an auction or halted.
- Backtests run the same phases on simulated time; market snapshots include `phase`
  (SDK: `Market.phase`, `Market.is_open`).
- Simulated traders: only market makers quote during an auction; the rest wait.
- Settings: `OPENING_AUCTION_SECONDS`, `BREAKER_MOVE`, `BREAKER_WINDOW_SECONDS`, `HALT_SECONDS`.
- Smoke test scenarios 0 (opening auction) and 9 (circuit breaker and reopening auction);
  the end-to-end run shortens the auction to 10 s and halts to 15 s.

### Changed
- Smoke test prices keep moves under the 5% circuit breaker.

### Fixed
- Since 0.6.0, news moving fair value more than 10% froze the simulated price: informed
  traders' limits fell outside the price band and every one was rejected. Simulated traders now
  keep limit prices within 9% of the last trade, so the price steps towards fair value.

## [0.6.0] — 2026-11-05 — Phase 4a: trading costs and order rules
### Added
- **Maker/taker fees** (0.02% / 0.10% of each fill's value), computed by the matching engine and
  sent with every fill (FIX `Commission`, tag 12). order-service stores them per execution and
  per order; portfolio-service charges them to cash and realized P&L and tracks `feesPaid`.
  A BUY reserves its worst-case fee up front.
- **Order rules** in the matching engine: 0.01 tick size, whole-share lots, ±10% price band
  around the last trade, and 5% MARKET order protection (closes the gap where a MARKET buy could
  cost more than its reservation).
- Backtests charge the same fees and follow the same rules; results include `feesPaid`, fills
  carry their fee, and `"fees": false` (SDK `fees=False`, CLI `--no-fees`) runs without fees.
- Web app: fee estimate and tick check on the order ticket, fees per order, fees in the
  portfolio's realized P&L, a Fees column on Backtests, and a **before fees** label on older runs.
- Smoke test scenario 8 exercises tick, band, lot and MARKET protection live.
- Versioning: `VERSION` file, this changelog, `vX.Y.Z` tags for every release so far.
- Rules are configurable: `MAKER_FEE_RATE`, `TAKER_FEE_RATE`, `TICK_SIZE`, `LOT_SIZE`,
  `PRICE_BAND`, `MARKET_PROTECTION`.

### Changed
- Realized P&L is now after fees; the same strategy on the same seed returns slightly less than
  before.
- Flyway migrations: exchange `V3__trade_fees`, order `V3__fees`, portfolio `V2__fees`.
- `__pycache__/` is git-ignored.

### Fixed
- Trades were stored with a 1970 `executed_at` (epoch milliseconds read as nanoseconds).
- `build.sh` could deploy a stale matching engine: services are now built with `mvn clean package`.

## [0.5.2] — 2026-11-05 — PR #7
### Added
- Flyway migrations for all five databases; Hibernate now only validates the schema.
- Full-stack end-to-end CI job (`scripts/e2e.sh`) running both smoke suites on fresh databases.
### Fixed
- The web app crashed on a brand-new Kafka (topics missing); it now creates them and retries.
- `build.sh` / `e2e.sh` were not executable in git.
- Exchange idled at ~90% CPU (busy-spin); blocking wait strategy by default.
- Smoke tests assumed instant effects and a two-sided book right after startup.

## [0.5.1] — 2026-11-05 — PR #6
### Fixed
- Orders stuck after a FIX reconnect with cash reserved forever: stale orders are cancelled on logon.
- A fill could be lost while portfolio-service was down: fills are recorded first and retried.
- Portfolio money operations are idempotent (`Idempotency-Key`).
- Internal services exposed: ports bound to localhost, actuator limited to health/info, random JWT secret by default, 404 for unknown URLs.

## [0.5.0] — 2026-11-05 — PR #5
### Added
- Backtests page: run built-in strategies, compare up to six runs, re-run with the same seed.
- Python SDK can upload backtest results to the web app.

## [0.4.0] — 2026-11-05 — PR #4
### Added
- `matching-core` library shared by the exchange and the backtest engine.
- Deterministic backtest engine in market-simulator (`/api/backtests`).
- Python SDK `exchange_sim` with backtest and live modes and four example strategies.

## [0.3.0] — 2026-11-05 — PR #3
### Added
- MERN web app: Trade, Portfolio, Leaderboard and Market pages, live order book and trades over WebSocket.

## [0.2.0] — 2026-11-05 — PR #2
### Added
- market-simulator: 21 simulated traders around a hidden fair value.
- Exchange routes reports per broker session, publishes book depth, cancels orders on disconnect.
- Prices come from real trades.

## [0.1.0] — 2026-11-05 — PR #1
### Added
- Full order lifecycle with cash/share reservations, per-fill settlement and cancels; realised P&L.
- CI workflow.
