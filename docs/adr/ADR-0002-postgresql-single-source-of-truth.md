---
id: ADR-0002
title: PostgreSQL 19 as single source of truth, no Redis
type: adr
status: approved
visibility: public
summary: Orders, offers, rider load, payments, idempotency keys, events and the job queue all live in PostgreSQL. Redis is left out of the first version.
code: [docker-compose.yml, src/main/resources/db/migration/V1__accounts.sql]
tests: [src/test/java/com/indiaai/tomato/testing/TestDatabase.java]
related: [BENCH-0003, ADR-0011, ADR-0014, ADR-0003, ADR-0004, ADR-0006, DOM-0003]
supersedes: []
superseded_by: []
---

# Context

The hardest requirement is correctness under parallel dispatch: one rider per order, and no rider above capacity. That needs order, offer and rider load to change atomically. The brief allows Redis GEO, PostGIS or similar for locations.

# Decision

We propose PostgreSQL 19 as the only stateful component. It holds business state, an append-only event log, the job queue (ADR-0004) and the latest rider locations (ADR-0006).

**No Redis, also not as an option.** An earlier version of this decision allowed Redis for rider positions, to publish a comparison. That is dropped: PostgreSQL meets the need with room to spare (BENCH-0003: 500 pings a second, the load of a whole city, on a laptop; the test of the brief sends 20). Reconsider with a second application server, or when pings no longer meet their target.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| PostgreSQL plus Redis for locations | Very cheap writes, built-in geo queries | A second system to run and explain on a small host; nearest-rider selection would combine two stores that can disagree. 100 riders at one ping per 5 s is 20 writes/s |
| Message broker for the queue | Purpose-built delivery | The enqueue could not share the order's transaction without an outbox |

# Consequences

- Invariants can be database constraints and transactions rather than application discipline.
- PostgreSQL is a single point of failure and the first bottleneck. If location writes outgrow PostgreSQL, the location store moves out first, because it is advisory (DOM-0003, rule 8).

# Enforcement and verification

- Integration tests run on real PostgreSQL 19, never an in-memory substitute.
- Measured without dispatch: 500 pings a second on a laptop, 99 of 100 under 15 ms (BENCH-0003).
- Pings while dispatch runs, at the 20 a second of the test: BENCH-0004.

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-22: owner confirmed the first version without Redis; benchmarks decide whether it is ever added. The rest is still proposed.
- 2026-12-23: approved by the owner, with the benchmark as the condition for ever adding Redis.
- 2026-12-24: the owner asked for Redis as an option that can be switched on, to measure the difference. Default and source of truth stay PostgreSQL.
- 2026-12-24: "2 GB host" became "small host" with the approval of the owner, because the server is not chosen yet. The reason is unchanged.
- 2026-12-25: the owner dropped the optional Redis variant for good: the load does not need it, and it would be a second system to run and explain.
