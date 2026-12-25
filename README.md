# Tomato Live

Backend for order dispatch and live tracking: customers order, restaurants prepare, riders deliver. Java 27, Spring Boot 4.2, PostgreSQL 19.

## Status

Everything runs locally and is tested. The public server is being set up.

| Part | State |
|---|---|
| Login, roles, validation, one error format | Done |
| Evaluation hook that creates test actors | Done |
| API page, Postman collection, demo users | Done, grows with each part |
| Orders: creation without duplicates, status changes, cancellation | Done |
| Payment webhook: signed events, each applied once | Done |
| Rider locations: pings, offline after 60 seconds, search for the nearest rider | Done |
| Dispatch: offers to the nearest free rider, 30 seconds each | Done |
| Live tracking: status, rider and arrival time as server-sent events | Done |
| AI support from real order data, delay reasons for operations | Done |
| Simulator: 200 orders, 100 moving riders | Done |
| Rate limits for each user | Done |
| Surge: when riders are scarce, two orders of one restaurant on one route go to one rider | Done |
| Server: containers, HTTPS, backup | Ready, deployment pending |

**Start with [ARCHITECTURE.md](ARCHITECTURE.md):** the parts, why no order gets two riders, the decisions with their price, and what was measured. The exact behaviour of each part is in the [specifications](docs/README.md#specifications).

## Run it

Needs JDK 27 and Docker with Compose.

```sh
cp .env.example .env
```

In `.env`, set `TOMATO_DB_PASSWORD`, set `TOMATO_JWT_SECRET` to the output of `openssl rand -base64 48`, and choose a `TOMATO_PAYMENT_WEBHOOK_SECRET`. For support answers worded by AI, set `TOMATO_GEMINI_API_KEY`; without a key, write `TOMATO_AI_PROVIDERS=none`, and a fixed text answers from the same facts. Then:

```sh
docker compose up -d --wait
./gradlew bootRun
```

- API page: <http://localhost:8080/docs>
- Health: <http://localhost:8080/actuator/health>

## Simulate a busy evening

```sh
./simulator.py
```

[`simulator.py`](simulator.py) places 200 orders and lets 100 riders move, accept and deliver through the public API, while customers follow their order live. It needs only Python 3 and `TOMATO_EVAL_ENABLED=true`, takes under three minutes, and fails if an order gets two riders or a rider more orders than places. Another address, and the load of 300 orders in 2 minutes:

```sh
SIM_ORDERS=300 SIM_SECONDS=120 ./simulator.py http://localhost:8080
```

[What it checks and the results](docs/testing/TEST-0003-simulator.md).

## Try it

- [Demo users for each role](docs/runbooks/RUN-0001-local-postgresql.md#demo-users), created by `scripts/seed.sh`
- [Postman collections](docs/runbooks/RUN-0003-postman.md) with every endpoint and a few whole stories
- Follow an order live: `curl -N localhost:8080/api/orders/{id}/track -H "Authorization: Bearer <token>"`, see [SPEC-0005](docs/specs/SPEC-0005-live-tracking.md)
- Ask about an order: `POST /api/support/ask` with `{"question": "Why is it late?"}`, see [SPEC-0007](docs/specs/SPEC-0007-ai-support.md)
- `POST /api/eval/actors` returns test actors with tokens. It exists only with `TOMATO_EVAL_ENABLED=true`

## Test it

```sh
./gradlew check
```

The tests start their own PostgreSQL 19 in Docker. [What they prove and why they work the way they do](docs/testing/TEST-0001-test-overview.md). See also [formatting, linting and Git hooks](docs/runbooks/RUN-0002-development-checks.md).

## Deploy it

Three containers on one small server, HTTPS included: [RUN-0004](docs/runbooks/RUN-0004-deployment.md).

## How it is built

One application with one package for each feature, and PostgreSQL as the only store: [ARCHITECTURE.md](ARCHITECTURE.md). The [documentation](docs/README.md) holds the decisions with their rejected alternatives, the domain rules and the specifications.
