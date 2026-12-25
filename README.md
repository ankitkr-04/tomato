# Tomato Live: food delivery dispatch and live tracking backend

Backend for order dispatch and live tracking: customers order, restaurants prepare, riders deliver. Java 27, Spring Boot 4.2, PostgreSQL 19.

## Status

**Live: <https://tomato.ankitkr.dev/docs>.** Every endpoint can be tried there; [test logins](#test-logins) are below.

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
| Public server: containers, HTTPS, nightly backup | Done |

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

**[Using the API](docs/API.md):** every endpoint, and one order from start to end with commands to copy.

- [Demo users for each role](docs/runbooks/RUN-0001-local-postgresql.md#demo-users), created by `scripts/seed.sh`
- [Postman collections](docs/runbooks/RUN-0003-postman.md) with every endpoint and a few whole stories
- Follow an order live: `curl -N localhost:8080/api/orders/{id}/track -H "Authorization: Bearer <token>"`, see [SPEC-0005](docs/specs/SPEC-0005-live-tracking.md)
- Ask about an order: `POST /api/support/ask` with `{"question": "Why is it late?"}`, see [SPEC-0007](docs/specs/SPEC-0007-ai-support.md)
- `POST /api/eval/actors` returns test actors with tokens. It exists only with `TOMATO_EVAL_ENABLED=true`

## Test logins

On <https://tomato.ankitkr.dev>, all with the password `tomato-live-demo`:

| Username | Role | Details |
|---|---|---|
| `customer1`, `customer2` | Customer | In Bengaluru, near the restaurants |
| `restaurant1`, `restaurant2` | Restaurant | |
| `rider1`, `rider2` | Rider | Carry 2 orders and 1 order. A rider is offline until the first position is sent |

On the page [`/docs`](https://tomato.ankitkr.dev/docs): send `POST /api/auth/login`, copy the `token`, press "Authorize" and paste it. There is no public admin login, because an admin may create users and cancel the orders of others.

- **Any number of test users:** `POST /api/eval/actors` with `{"riders": 1, "restaurants": 1, "customers": 1, "near": {"lat": 12.97, "lng": 77.59}, "rider_capacity": 2}` returns a ready token for each.
- **On your own machine,** `scripts/seed.sh` creates the same six users with the password you set as `TOMATO_SEED_PASSWORD`. The admin is the one named in `.env`.

## Test it

```sh
./gradlew check
```

The tests start their own PostgreSQL 19 in Docker. [How we test](docs/TESTING.md): the kinds of tests, how a race is forced, how to add one. [What each test proves](docs/testing/TEST-0001-test-overview.md).

## Deploy it

Three containers on one small server, HTTPS included. [How we deploy, and why like this](docs/DEPLOYMENT.md); the [steps with all commands](docs/runbooks/RUN-0004-deployment.md).

## How AI was used

The code and most of the documents were written by an AI coding agent (Claude Code). The author set the requirements, asked for the reasons behind each design, approved or refused the proposals, and tried the result.

| Where | What AI did | How it was checked |
|---|---|---|
| Design | Proposed each contract with the options that were rejected | Discussed before the code was written. Risky parts (dispatch, payment, login) needed an explicit yes |
| Code and tests | Wrote them | Forced races against a real PostgreSQL, and mistakes planted on purpose to see whether a test notices ([TEST-0001](docs/testing/TEST-0001-test-overview.md)) |
| Speed and memory | Wrote the load tests | The expected result was written down before each run, and wrong expectations stay in the [benchmarks](docs/README.md#benchmarks) |
| Research | Summarised sources on dispatch, tracking and hosting | Treated as a hint. Our own measurement decided, for example against hexagons for the nearest rider |
| In the product: support answers | A model only words facts that code has read | Code compares every status, number and cause with the facts and otherwise sends a fixed text |

**Where AI is not used:** choosing the rider, the arrival time, the reasons for delays and everything about money are plain rules in code, because each must be exact and explainable.

## Security

Signed tokens, four roles, one list of open addresses, signed payments, and what is still missing: [Security](docs/SECURITY_DESIGN.md).

## How it is built

One application with one package for each feature, and PostgreSQL as the only store: [ARCHITECTURE.md](ARCHITECTURE.md). To change it: [Working on the code](docs/DEVELOPMENT.md). The [documentation](docs/README.md) holds the decisions with their rejected alternatives, the domain rules and the specifications.

## License

[MIT](LICENSE)
