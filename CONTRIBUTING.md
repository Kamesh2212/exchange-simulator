# Contributing

Thanks for helping with the Exchange Simulator. This guide covers setting up, testing, the way
changes are made and released, and the rules that keep the system correct. How the system is
built is in [ARCHITECTURE.md](ARCHITECTURE.md); how the market behaves is in
[docs/TRADING.md](docs/TRADING.md).

- [Set up](#set-up)
- [Build and run](#build-and-run)
- [Tests](#tests)
- [Making a change](#making-a-change)
- [Versioning and releases](#versioning-and-releases)
- [Ground rules for the code](#ground-rules-for-the-code)
- [Common tasks](#common-tasks)
- [Windows notes](#windows-notes)
- [Reporting problems](#reporting-problems)

## Set up

You need:

- **Docker** with Compose (Docker Desktop on Windows / macOS)
- **JDK 21+** and **Maven 3.9+** (CI uses JDK 21)
- **Node.js 22+** (only for working on the web app outside Docker)
- **Python 3.9+** (smoke tests and the SDK)

```bash
git clone https://github.com/Kamesh2212/exchange-simulator.git
cd exchange-simulator
cp .env.example .env      # optional: local overrides; never commit .env
```

## Build and run

```bash
./build.sh                       # installs matching-core, then builds every service jar
docker compose up -d --build     # starts the whole stack (the Dockerfiles copy the jars)
docker compose ps                # all healthy after about a minute
```

The app is on http://localhost:3000. After changing Java code, run `./build.sh` again before
`docker compose up -d --build` — the images are built from the jars in `target/`.

Working on the web app with hot reload (the rest of the stack running in Docker):

```bash
cd web/server && npm install && npm run dev    # gateway on :3000
cd web/client && npm install && npm run dev    # Vite on :5173, proxies /api and /ws to :3000
```

## Tests

Unit tests need no infrastructure:

```bash
(cd matching-core && mvn install)                     # matching engine — install it before the services
(cd ExchangeService && mvn test "-Dtest=!*ApplicationTests" -Dsurefire.failIfNoSpecifiedTests=false)
(cd order-service && mvn test "-Dtest=!*ApplicationTests" -Dsurefire.failIfNoSpecifiedTests=false)
(cd portfolio-service && mvn test "-Dtest=!*ApplicationTests" -Dsurefire.failIfNoSpecifiedTests=false)
(cd market-simulator && mvn test)                     # simulated traders, backtests
(cd web/server && npm test)                           # gateway
(cd web/client && npm test && npm run build)          # UI logic, type-check, build
(cd sdk/python && python -m unittest discover -s tests)
```

(The `*ApplicationTests` context-load tests need a running database, so they're skipped.)

Against a running stack:

```bash
python scripts/smoke_test.py       # exchange, orders, settlement, rules, auctions, halts, order types
python scripts/web_smoke_test.py   # web gateway: accounts, trading, leaderboard, backtests
```

The smoke test waits for a real 30 s opening auction and a 2-minute halt, so it takes a few
minutes against the default settings.

End to end on **fresh databases**, as CI does (stop your normal stack first; its data isn't
touched):

```bash
docker compose down
./scripts/e2e.sh          # builds, starts an isolated stack, runs both smoke suites, tears down
KEEP=1 ./scripts/e2e.sh   # ...and leaves the test stack running to investigate
```

CI (`.github/workflows/ci.yml`) runs on every push and pull request: each Java module, the web
app, the SDK, a compose / secrets check, and the full end-to-end run.

## Making a change

1. **Branch** from `main`: `feat/...`, `fix/...`, `docs/...`, `chore/...`.
2. **Commit** in small logical steps with
   [Conventional Commits](https://www.conventionalcommits.org/): `feat(engine): ...`,
   `fix(orders): ...`, `test(e2e): ...`, `docs: ...`, `chore: ...`. Say *why* in the body.
3. **Add tests** with every behaviour change — a unit test where the logic lives, and a smoke
   test scenario if it changes what a user sees end to end.
4. **Run the checks** above, including `./scripts/e2e.sh` for anything that touches more than one
   service.
5. **Open a pull request** describing what changed, why, and how you tested it. CI must pass.
6. Pull requests are merged with a **merge commit** (no squash), and **branches are kept** after
   merging so the history stays readable.

Before committing, make sure no credentials slipped in: CI's **"Guard against committed
secrets"** step (in `.github/workflows/ci.yml`) fails the build if known credential patterns
appear anywhere outside `.github/`. Run the same `git grep` from that step locally on your staged
files (add `--cached`). Don't copy the pattern into other files — the guard would match its own
text.

## Versioning and releases

Versions are `MAJOR.MINOR.PATCH`: MAJOR for a milestone, MINOR for new features, PATCH for fixes
and small changes. A PR that changes behaviour:

- bumps the version in `VERSION`, `web/server/package.json` and `web/client/package.json` (and
  the `version` on lines 3 and 9 of their `package-lock.json`), `sdk/python/pyproject.toml` and
  `sdk/python/exchange_sim/__init__.py` — all together (the Maven modules stay at
  `0.0.1-SNAPSHOT`);
- adds an entry to [CHANGELOG.md](CHANGELOG.md).

After the merge, the merge commit on `main` is tagged `vX.Y.Z`; milestones also get a GitHub
release.

## Ground rules for the code

These protect correctness — please keep to them.

**Matching engine (`matching-core`)**
- No I/O, no threads, no wall clock: time comes from the injected clock. The exchange and
  backtests both run it, and must keep behaving identically.
- Every rule change gets unit tests (`MarketRulesTest`, `AuctionAndBreakerTest`, `StopOrderTest`,
  `MatchingEngineTest`).

**Exchange**
- Anything that touches a book or the order→session map runs on the matching thread — publish an
  event through the ring buffer (as `SESSION_LOGOUT` and `TIMER` do) instead of calling the
  engine from another thread.
- FIX `Text` must be plain ASCII (use `OrderStatusPublisher.text(...)`): a multi-byte character
  breaks the checksum and the receiver silently drops the message.

**Money**
- Use `BigDecimal`, 4 decimal places in the databases.
- Every portfolio operation that can be retried carries an `Idempotency-Key`.
- order-service records a fill before settling it, and sends an order to the exchange only after
  its transaction commits. Don't reorder these.

**Database**
- Schemas change only through a **new** Flyway migration, `V<n>__what_changed.sql`, in the
  service's `db/migration`. Never edit a migration that has been released.
- Don't add CHECK constraints on enum columns.

**Configuration and secrets**
- Settings go in `ConfigService/src/main/resources/config-repo/*.yml` as
  `${ENV_VAR:default}`; secrets only ever come from the environment.
- Internal services stay bound to `127.0.0.1` in `docker-compose.yml`.

**Simulated market**
- The traders' calibration (order-flow sensitivity, inventory limits, cooldowns, the 9% price
  cap) keeps prices close to fair value. Stronger reactions to order flow compound and make prices
  run away. After changing it, run the market for a few minutes and compare price with fair value
  in `curl localhost:8090/api/simulator/status`.

**Web app**
- The gateway takes the user from the session, never from the request.
- Keep the UI's wording plain — explain what an order will do before it's sent.
- Keep TradingView's chart attribution (`attributionLogo`) and the footer notices: the chart
  library's licence requires them.

## Common tasks

**Add a market rule or setting** — add it to `MarketRules` or `SessionRules` with tests, wire
it in `ExchangeService/.../config/MatchingConfig.java` with a `@Value` default, add the
`${ENV:default}` entry to `config-repo/exchange-service.yml`, document it in
[docs/TRADING.md](docs/TRADING.md).

**Add a database column** — new migration + entity field + test; check it starts on an existing
database (`docker compose up` on your current data) as well as a fresh one (`./scripts/e2e.sh`).

**Add a built-in backtest strategy** — `web/server/src/strategies.js` (parameters, defaults,
bounds), with a test in `web/server/test/backtests.test.js`; it appears on the Backtests page.

**Add an SDK example** — `sdk/python/examples/`; CI checks every example compiles.

## Windows notes

- Run `./build.sh` and `./scripts/e2e.sh` from **Git Bash**.
- `python3` may be a Microsoft Store stub; use `python` (`e2e.sh` detects this).
- New shell scripts must be executable in git: `git update-index --chmod=+x path/to/script.sh`.
- Files are checked out with Windows line endings; edit tools that match exact text may need to
  allow for `\r\n`.

## Reporting problems

Open an issue with what you did, what you expected, what happened, and the relevant logs
(`docker compose logs --tail 200 <service>`). For a wrong trade or balance, include the order ids.

By contributing you agree that your contributions are licensed under the [MIT License](LICENSE).
