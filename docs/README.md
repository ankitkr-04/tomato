# Documentation

Tomato Live is an order dispatch and live tracking backend. The guides below explain it in plain words. The numbered documents after them are the exact decisions, rules and behaviour; if the two differ, the numbered ones are right.

**Status:** `approved` documents are settled, a `deprecated` one was replaced. A `proposed` decision or specification would describe intent, not implemented behaviour; there is none at the moment. A `draft` is written but not reviewed. The runbooks describe what exists, and the benchmarks what was measured, including wrong expectations. The [README](../README.md) shows what is built.

## Start here

| Guide | Answers |
|---|---|
| [ARCHITECTURE.md](../ARCHITECTURE.md) | The parts, the data, the important decisions, known limits |
| [Using the API](API.md) | Every endpoint, one order from start to end, all error codes |
| [How dispatch works](DISPATCH.md) | How an order gets its rider, and why never two, with the worst moments and their tests |
| [Security](SECURITY_DESIGN.md) | Login, roles, whose data is whose, signed payments, secrets, attacks to try, what is missing |
| [Research](RESEARCH.md) | What we read before deciding, what we took from it, and where we decided otherwise |
| [How we test](TESTING.md) | The kinds of tests, how to run them, how a race is forced, how to add one, results |
| [Working on the code](DEVELOPMENT.md) | Set up, daily commands, folders, how we write code, adding an endpoint or a migration |
| [How we deploy](DEPLOYMENT.md) | The server, what happens at a deployment and why, backup, what happens when something breaks |

## Decisions

| Document | Status |
|---|---|
| [ADR-0001: One deployable modular monolith](adr/ADR-0001-modular-monolith.md) | approved |
| [ADR-0002: PostgreSQL 19 as single source of truth, no Redis](adr/ADR-0002-postgresql-single-source-of-truth.md) | approved |
| [ADR-0003: Plain SQL with JdbcClient and explicit transactions](adr/ADR-0003-plain-sql-explicit-transactions.md) | approved |
| [ADR-0004: Dispatch queue in PostgreSQL with SKIP LOCKED](adr/ADR-0004-dispatch-queue-in-postgresql.md) | approved |
| [ADR-0005: Reserve rider capacity when an offer is made](adr/ADR-0005-reserve-capacity-at-offer-time.md) | approved |
| [ADR-0006: Latest rider locations in an unlogged table](adr/ADR-0006-rider-locations-unlogged-table.md) | approved |
| [ADR-0007: Server-Sent Events for live tracking](adr/ADR-0007-sse-live-tracking.md) | approved |
| [ADR-0008: Process payment webhooks synchronously and idempotently](adr/ADR-0008-synchronous-idempotent-webhook.md) | approved |
| [ADR-0009: Code computes support facts, the model only words them](adr/ADR-0009-grounded-ai-support.md) | approved |
| [ADR-0010: Java 27, with Java 25 LTS as fallback](adr/ADR-0010-java-version.md) | approved |
| [ADR-0011: Keep undecided rules behind small replaceable policies](adr/ADR-0011-replaceable-policies.md) | approved |
| [ADR-0012: Cancellation rules and where they live](adr/ADR-0012-cancellation-rules.md) | deprecated, replaced by ADR-0013 |
| [ADR-0013: Whoever causes an order to end early bears the loss](adr/ADR-0013-ending-an-order-early.md) | approved |
| [ADR-0014: Find the nearest rider with a square and an exact distance](adr/ADR-0014-nearest-rider-square-then-distance.md) | approved |
| [ADR-0015: One small server with containers](adr/ADR-0015-one-server-with-containers.md) | approved |
| [ADR-0016: Orders that are never paid are cancelled after an hour](adr/ADR-0016-unpaid-orders-end.md) | approved |

## Domain rules

| Document | Status |
|---|---|
| [DOM-0001: Order state machine](domain/DOM-0001-order-state-machine.md) | approved |
| [DOM-0002: Offer lifecycle](domain/DOM-0002-offer-lifecycle.md) | approved |
| [DOM-0003: Core invariants and where they are enforced](domain/DOM-0003-core-invariants.md) | approved |

## Specifications

| Document | Status |
|---|---|
| [SPEC-0001: Authentication, roles, validation and errors (M1)](specs/SPEC-0001-auth-and-roles.md) | approved |
| [SPEC-0002: Orders (M2)](specs/SPEC-0002-orders.md) | approved |
| [SPEC-0003: Rider location ingestion (M3)](specs/SPEC-0003-rider-locations.md) | approved |
| [SPEC-0004: Dispatch and offers (M4)](specs/SPEC-0004-dispatch.md) | approved |
| [SPEC-0005: Live tracking and ETA (M5)](specs/SPEC-0005-live-tracking.md) | approved |
| [SPEC-0006: Payment webhook (M6)](specs/SPEC-0006-payment-webhook.md) | approved |
| [SPEC-0007: AI support and delay reasons (M7)](specs/SPEC-0007-ai-support.md) | approved |
| [SPEC-0008: Evaluation test hooks](specs/SPEC-0008-evaluation-hooks.md) | approved |
| [SPEC-0009: Rate limits](specs/SPEC-0009-rate-limits.md) | approved |
| [SPEC-0010: Two orders on one route, when riders are scarce](specs/SPEC-0010-pairs-and-surge.md) | approved |

## Runbooks

| Document | Status |
|---|---|
| [RUN-0001: Local PostgreSQL 19 and demo users for development](runbooks/RUN-0001-local-postgresql.md) | approved |
| [RUN-0002: Formatting, linting and Git hooks](runbooks/RUN-0002-development-checks.md) | approved |
| [RUN-0003: Trying the API with Postman](runbooks/RUN-0003-postman.md) | approved |
| [RUN-0004: Deploying to one small server](runbooks/RUN-0004-deployment.md) | approved |

## Testing

What the tests prove, why they work the way they do, and every result.

| Document | Status |
|---|---|
| [TEST-0001: What the tests prove, and why they work this way](testing/TEST-0001-test-overview.md) | approved |
| [TEST-0002: Is a support answer true, and do the models understand messy questions?](testing/TEST-0002-ai-support.md) | approved |
| [TEST-0003: Does a whole busy evening work, seen from outside?](testing/TEST-0003-simulator.md) | approved |
| [Results in detail](testing/results), one row for each scenario | written by scripts |

## Benchmarks

| Document | Status |
|---|---|
| [BENCH-0001: Nearest rider search with plain numbers and with PostGIS](benchmarks/BENCH-0001-nearest-rider-search.md) | approved |
| [BENCH-0002: Can hexagon steps replace a real distance?](benchmarks/BENCH-0002-hexagon-steps-as-distance.md) | approved |
| [BENCH-0003: Rider pings through the whole application](benchmarks/BENCH-0003-rider-pings-over-http.md) | approved |
| [BENCH-0004: Dispatch under load](benchmarks/BENCH-0004-dispatch-under-load.md) | approved |
| [BENCH-0005: A request that gets no database connection](benchmarks/BENCH-0005-no-free-connection.md) | approved |
| [BENCH-0006: Live tracking with many open streams](benchmarks/BENCH-0006-live-tracking.md) | approved |
| [BENCH-0007: Which free models answer in time](benchmarks/BENCH-0007-free-ai-models.md) | approved |
| [BENCH-0008: Two orders on one route in a surge](benchmarks/BENCH-0008-pairs-in-a-surge.md) | approved |
| [BENCH-0009: How much memory the whole system needs](benchmarks/BENCH-0009-memory-of-the-whole-system.md) | approved |
| [BENCH-0010: What looking for unpaid orders costs](benchmarks/BENCH-0010-looking-for-unpaid-orders.md) | draft |
| [BENCH-0011: What the admin overviews cost with many old orders](benchmarks/BENCH-0011-admin-overviews.md) | draft |
