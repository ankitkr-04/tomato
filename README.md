# Tomato Live: food delivery dispatch and live tracking backend

Backend for order dispatch and live tracking: customers order, restaurants prepare, riders deliver. Java 27, Spring Boot 4.2, PostgreSQL 19.

## Status

**Live: <https://tomato.ankitkr.dev>.** The page lists every endpoint, and each can be tried there; [test logins](#test-logins) are below. Everything in this table is done and runs there.

| Brief | What it does here | Rules | Proof |
|---|---|---|---|
| M1 Login and roles | Signed tokens, four roles, one list of open addresses, one error format | [SPEC-0001](docs/specs/SPEC-0001-auth-and-roles.md) | [AccessMatrixTests](src/test/java/com/indiaai/tomato/AccessMatrixTests.java), [ErrorFormatTests](src/test/java/com/indiaai/tomato/ErrorFormatTests.java) |
| M2 Orders | Only legal steps, checked in Java and by a database trigger. The same `Idempotency-Key` never makes two orders | [SPEC-0002](docs/specs/SPEC-0002-orders.md) | [OrderCreationTests](src/test/java/com/indiaai/tomato/orders/OrderCreationTests.java), [OrderStatusTests](src/test/java/com/indiaai/tomato/orders/OrderStatusTests.java) |
| M3 Rider locations | One overwritten row for each rider; silent for 60 seconds is offline | [SPEC-0003](docs/specs/SPEC-0003-rider-locations.md) | [RiderPingTests](src/test/java/com/indiaai/tomato/riders/RiderPingTests.java), [BENCH-0003](docs/benchmarks/BENCH-0003-rider-pings-over-http.md) |
| M4 Dispatch | The nearest free rider within 5 km, then 10 km, has 30 seconds, then the next one | [SPEC-0004](docs/specs/SPEC-0004-dispatch.md) | [OfferTests](src/test/java/com/indiaai/tomato/dispatch/OfferTests.java), [BENCH-0004](docs/benchmarks/BENCH-0004-dispatch-under-load.md) |
| M5 Live tracking | Status, position and arrival time as server-sent events | [SPEC-0005](docs/specs/SPEC-0005-live-tracking.md) | [TrackingTests](src/test/java/com/indiaai/tomato/tracking/TrackingTests.java), [BENCH-0006](docs/benchmarks/BENCH-0006-live-tracking.md) |
| M6 Payments | Signed events, each applied once. An order that nobody pays ends after an hour | [SPEC-0006](docs/specs/SPEC-0006-payment-webhook.md) | [WebhookSignatureTests](src/test/java/com/indiaai/tomato/payments/WebhookSignatureTests.java), [PaymentTests](src/test/java/com/indiaai/tomato/payments/PaymentTests.java) |
| M7 AI support | Code collects the facts, a model words them, code checks the text | [SPEC-0007](docs/specs/SPEC-0007-ai-support.md) | [SupportTests](src/test/java/com/indiaai/tomato/support/SupportTests.java), [TEST-0002](docs/testing/TEST-0002-ai-support.md) |
| G1 Race tests | The worst moment is forced, not hoped for | [How we test](docs/TESTING.md#how-a-race-is-forced) | [DispatchRaceTests](src/test/java/com/indiaai/tomato/dispatch/DispatchRaceTests.java) |
| G2 Simulator | 200 orders and 100 moving riders through the public API | [TEST-0003](docs/testing/TEST-0003-simulator.md) | [`simulator.py`](simulator.py) |
| Bonus | Two orders on one route, surge, rate limits for each user | [SPEC-0010](docs/specs/SPEC-0010-pairs-and-surge.md), [SPEC-0009](docs/specs/SPEC-0009-rate-limits.md) | [PairRaceTests](src/test/java/com/indiaai/tomato/dispatch/PairRaceTests.java), [RateLimitTests](src/test/java/com/indiaai/tomato/limits/RateLimitTests.java) |

**Start with [ARCHITECTURE.md](ARCHITECTURE.md):** the parts, why no order gets two riders, the decisions with their price, what happens when something fails, and what was measured.

## Look at it in three minutes

Needs only Python 3 and a copy of this repository. It plays a small evening on the live server, with test users that it creates itself, and fails if any rule is broken:

```sh
SIM_ORDERS=20 SIM_RIDERS=15 SIM_SILENT_RIDERS=2 SIM_SECONDS=2 SIM_SPEED=200 ./simulator.py https://tomato.ankitkr.dev
```

To follow one order by hand, from the kitchen to the door: [the commands to copy](docs/API.md).

## Three questions about the hard part

**How is a double assignment prevented?** A worker takes the waiting order, locks the nearest free rider, takes one of that rider's places and saves the offer, all in one transaction. Other workers skip what is locked. Behind that, a unique index allows one live offer for each order, and a check keeps every rider within the capacity, so even wrong code could not break these two rules.

**What if a rider accepts after the 30 seconds?** The answer is 409 `OFFER_EXPIRED`. The clock of the database decides, read after the locks are held, whether or not a worker has noticed the end of the offer yet.

**How do location writes scale?** Each ping overwrites one row in a table that PostgreSQL does not log. 1,000 pings a second, which is 5,000 riders, were answered in under 3 ms in 95 of 100 cases, on a laptop.

More: [How dispatch works](docs/DISPATCH.md), with every worst moment and its test.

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

- API page: <http://localhost:8080>
- Health: <http://localhost:8080/actuator/health>

Every setting stands in [.env.example](.env.example) with its default and what it does: the search radius, the waits, the limits, the AI models. The 30 and 60 seconds of the brief are settings too.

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

**I made the decisions, an AI coding agent wrote the code.** I set the requirements and the limits. For each risky part, Claude Code first had to write down a contract: what it would build, which other ways there are, and what each one costs. I asked for reasons, changed it or refused it, and only then was it built. The code and most of the documents were typed by the agent, under these decisions.

**What I decided, changed or refused**

| Subject | My part |
|---|---|
| One store | No Redis until a measurement shows that it is needed. None did ([ADR-0002](docs/adr/ADR-0002-postgresql-single-source-of-truth.md)) |
| Nearest rider | Asked why not hexagons or PostGIS, so both were measured ([BENCH-0001](docs/benchmarks/BENCH-0001-nearest-rider-search.md), [BENCH-0002](docs/benchmarks/BENCH-0002-hexagon-steps-as-distance.md)) |
| Cancellation | The rules stand in one class that can be replaced, and for each step it is clear who bears the loss ([ADR-0013](docs/adr/ADR-0013-ending-an-order-early.md)) |
| Dispatch | The wait between two searches grows, and every wait is a setting. An admin must not accept for a rider ([SPEC-0004](docs/specs/SPEC-0004-dispatch.md)) |
| Tracking | A restaurant sees the rider who comes for its order. 300 live views for one user instead of the proposed 20 ([SPEC-0005](docs/specs/SPEC-0005-live-tracking.md)) |
| AI support | Facts are prepared for the likely questions before a model is asked. The providers are a list in a setting, tried in turn, with a fixed text at the end ([SPEC-0007](docs/specs/SPEC-0007-ai-support.md)) |
| Bonus | Two orders on one ride stay on although the gain is small, and the small gain is written down ([BENCH-0008](docs/benchmarks/BENCH-0008-pairs-in-a-surge.md)) |
| Server | Measured with twice the expected load before I rented one. I chose, created and connected it ([ADR-0015](docs/adr/ADR-0015-one-server-with-containers.md)) |

**What was wrong, and what found it**

| Mistake | Found by |
|---|---|
| An order that nobody pays stayed open for ever, and a payment days later would still have started the kitchen | My question what happens to such an order ([ADR-0016](docs/adr/ADR-0016-unpaid-orders-end.md)) |
| When many requests waited for one locked order, all others hung for 30 seconds and got an error 500 | I doubted the agent's claim that this could happen and asked to force it. It did. Now the answer is 503 after 3 seconds ([BENCH-0005](docs/benchmarks/BENCH-0005-no-free-connection.md)) |
| Behind the proxy, the server stopped answering, without any error | The memory test, when the proxy got only 64 MB. With twice the load, which I had asked for, the planned 128 MB had hardly any room either, so it got 320 ([BENCH-0009](docs/benchmarks/BENCH-0009-memory-of-the-whole-system.md)) |
| Tests that passed in the build failed in the editor | I ran them there |
| An accept that came too late could still win | A test that forces this moment ([the trap](docs/DISPATCH.md#the-worst-moments)) |
| A thousand orders without a rider delayed all others by more than 4 seconds | The load test ([BENCH-0004](docs/benchmarks/BENCH-0004-dispatch-under-load.md)) |

**How the agent's work was checked:** against a real PostgreSQL, with forced races, with mistakes planted on purpose to see whether a test notices ([TEST-0001](docs/testing/TEST-0001-test-overview.md)), and with an expected result written down before each [benchmark](docs/README.md#benchmarks). Wrong expectations stay in the documents. AI tools also wrote the research reports, and one of our tests proved a common piece of their advice wrong ([Research](docs/RESEARCH.md)).

**AI in the product:** a model only words the support answers. Code compares the statuses, numbers and causes it recognises with the facts, and sends a fixed text when one is wrong. It knows patterns, not meaning, so a false sentence in unusual words can pass ([SPEC-0007](docs/specs/SPEC-0007-ai-support.md)). Choosing the rider, the arrival time, the reasons for delays and everything about money are plain rules in code, because each must be exact and explainable.

## Security

Signed tokens, four roles, one list of open addresses, signed payments, and what is still missing: [Security](docs/SECURITY_DESIGN.md).

## How it is built

One application with one package for each feature, and PostgreSQL as the only store: [ARCHITECTURE.md](ARCHITECTURE.md). To change it: [Working on the code](docs/DEVELOPMENT.md). The [documentation](docs/README.md) holds the decisions with their rejected alternatives, the domain rules and the specifications.

## Known limits

One server, no replacement for a rider who disappears after accepting, and an arrival time without real streets. The full list, and what would change when the city grows: [ARCHITECTURE.md](ARCHITECTURE.md#known-limits).

## License

[MIT](LICENSE)
