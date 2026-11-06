# Third-party notices

The Exchange Simulator's own code is under the [MIT License](LICENSE). It builds on the
open-source projects below, each under its own licence. This file lists the ones with notice
requirements and the main components; every dependency keeps its own licence and copyright.

## Required acknowledgements

**QuickFIX/J** (FIX engine, exchange-service, order-service, market-simulator) —
QuickFIX Software License, Version 1.0:

> This product includes software developed by quickfixengine.org (http://www.quickfixengine.org/).

**TradingView Lightweight Charts™** (price and equity charts in the web app) — Apache License 2.0:

> TradingView Lightweight Charts™
> Copyright (c) 2025 TradingView, Inc. https://www.tradingview.com/

The web app shows this notice with a link to TradingView in its footer, and the charts show
TradingView's attribution logo, as the library's licence requires.

## Main components and their licences

| Component | Used by | Licence |
|---|---|---|
| Spring Boot, Spring Cloud, Spring Kafka | Java services | Apache 2.0 |
| LMAX Disruptor | exchange-service | Apache 2.0 |
| QuickFIX/J | FIX connections | QuickFIX Software License 1.0 (BSD-style) |
| Hibernate ORM 7 | Spring Boot 4 services | Apache 2.0 |
| Hibernate ORM 6.6 | exchange-service | LGPL 2.1 (used unmodified, as a library) |
| Flyway (community) | database migrations | Apache 2.0 |
| PostgreSQL JDBC driver | Java services | BSD-2-Clause |
| Apache Kafka clients, Jackson | Java services | Apache 2.0 |
| Lombok | build time only | MIT |
| Express, Mongoose, ws, kafkajs, bcrypt and the rest of the web server's runtime dependencies | web/server | MIT, ISC, BSD or Apache 2.0 (checked for v1.0.0) |
| React, React Router | web/client | MIT |
| Tailwind CSS, Vite, TypeScript | web/client build | MIT / Apache 2.0 |
| TradingView Lightweight Charts | web/client | Apache 2.0 (attribution required, see above) |

The Python SDK uses only the Python standard library.

## Infrastructure (run, not redistributed)

`docker-compose.yml` pulls these images from their publishers; they are not part of this
repository and are used under their own terms: PostgreSQL (PostgreSQL License),
Redis 7 (BSD-3-Clause up to 7.2; later 7.x releases use RSALv2 / SSPLv1), Confluent Kafka
`cp-kafka` (Confluent Community License for Confluent components, Apache 2.0 for Apache Kafka),
MongoDB 7 (SSPL). Running them locally for this project is permitted; offering them as a hosted
service to others may not be — check their licences before doing so.
