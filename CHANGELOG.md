# Changelog

All notable changes to the Exchange Simulator. Versions follow `MAJOR.MINOR.PATCH`:

- **MAJOR** — big functionality / a milestone (v1.0.0 = Phase 4 complete).
- **MINOR** — new features (each feature PR).
- **PATCH** — bug fixes and small changes.

The current version is in [`VERSION`](VERSION); each release is a git tag `vX.Y.Z` on `main`.

## [Unreleased]

Planned (Phase 4, then v1.0.0):
- **0.6.0** — Phase 4a: maker/taker fees, tick and lot sizes, price bands, MARKET order protection.
- **0.7.0** — Phase 4b: circuit breakers and auctions (open, after a halt, optional close).
- **0.8.0** — Phase 4c: STOP / STOP_LIMIT orders, IOC / FOK in the REST API and web app, deeper book at startup.
- **1.0.0** — release: README screenshots, licence, release notes.

### Added
- Versioning: `VERSION` file, this changelog, `vX.Y.Z` tags for every release so far.

### Changed
- `__pycache__/` is git-ignored.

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
