#!/usr/bin/env bash
# Builds every service jar (needed before `docker compose up --build`).
set -euo pipefail
cd "$(dirname "$0")"
echo ">> installing matching-core (shared matching engine)"
(cd matching-core && mvn -q install -DskipTests)
for s in ConfigService discoveryService InstrumentService MarketDataService ExchangeService order-service portfolio-service market-simulator; do
  echo ">> building $s"
  (cd "$s" && mvn -q package -DskipTests)
done
echo "all services built"
