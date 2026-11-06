#!/usr/bin/env bash
# End-to-end test of the whole stack on FRESH databases, in an isolated Docker Compose project
# (its own containers' volumes), then torn down. Used by CI; safe to run locally — your normal
# stack's data volumes are not touched, but stop that stack first (container names are shared).
#
#   ./scripts/e2e.sh            build jars, start, test, tear down
#   KEEP=1 ./scripts/e2e.sh     leave the test stack running afterwards (for debugging)
set -euo pipefail
cd "$(dirname "$0")/.."

PROJECT=${E2E_PROJECT:-exchange-e2e}
# shorter auctions and halts so the auction / circuit-breaker scenarios don't wait minutes
export OPENING_AUCTION_SECONDS=${OPENING_AUCTION_SECONDS:-10}
export HALT_SECONDS=${HALT_SECONDS:-15}
# python3 on Linux/macOS; on Windows "python3" can be a Microsoft Store stub, so test it
if python3 -c "" >/dev/null 2>&1; then PY=python3; else PY=python; fi
compose() { docker compose -p "$PROJECT" "$@"; }

cleanup() {
  status=$?
  if [ $status -ne 0 ]; then
    echo "::group::container status"; compose ps || true; echo "::endgroup::"
    for s in exchange-service order-service portfolio-service market-simulator web market-data-service; do
      echo "::group::logs: $s"; compose logs --no-color --tail 150 "$s" || true; echo "::endgroup::"
    done
  fi
  if [ "${KEEP:-0}" != "1" ]; then compose down -v --remove-orphans >/dev/null 2>&1 || true; fi
  exit $status
}
trap cleanup EXIT

if [ "${SKIP_BUILD:-0}" != "1" ]; then ./build.sh; fi

echo ">> starting the stack (fresh volumes, project $PROJECT)"
compose up -d --build --wait --wait-timeout 600

echo ">> waiting for the simulated market to be trading"
for i in $(seq 1 60); do
  if curl -fs localhost:8090/api/simulator/status | $PY -c "import json,sys; s=json.load(sys.stdin); sys.exit(0 if s['running'] and s['connected'] and s['fills'] > 50 else 1)" 2>/dev/null; then
    echo "   market is live"; break
  fi
  if [ "$i" = 60 ]; then echo "market never started trading"; exit 1; fi
  sleep 5
done

echo ">> exchange + order lifecycle"
$PY scripts/smoke_test.py
echo ">> web gateway, accounts, backtests"
$PY scripts/web_smoke_test.py
echo ">> all end-to-end checks passed"
