#!/usr/bin/env bash
# Builds every service jar (needed before `docker compose up --build`).
set -euo pipefail
cd "$(dirname "$0")"
echo ">> installing matching-core (shared matching engine)"
(cd matching-core && mvn -q install -DskipTests)
for s in ConfigService discoveryService InstrumentService MarketDataService ExchangeService order-service portfolio-service market-simulator; do
  echo ">> building $s"
  # clean: otherwise a service whose own sources didn't change keeps the matching-core jar it
  # was first packaged with, and engine changes never reach its Docker image
  (cd "$s" && mvn -q clean package -DskipTests)
done
echo "all services built"
