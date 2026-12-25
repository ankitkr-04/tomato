---
id: ADR-0002
title: PostgreSQL 19 as single source of truth, no Redis
type: adr
status: approved
visibility: public
summary: Orders, offers, rider load, payments, idempotency keys, events, the job queue and rider positions all live in PostgreSQL. Why neither Redis nor the memory of the application holds the positions, and what is measured and what is not.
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

| Option | What it does better | Why not chosen | Reconsider when |
|---|---|---|---|
| Redis GEO for positions, PostgreSQL for the rest | Very cheap writes, search built in | It knows where riders are, but not who has a free place. Details below | A second application server, or thousands of positions a second |
| Positions in the memory of the application | Probably the fastest of all: no network and no database. Nothing to install | The same gap as with Redis, and it is empty after every new version. Details below | Pings slow the database down while there is still one application |
| Redis for the job queue | Workers are woken at once | An order and its job would be saved in two systems. A crash between the two loses one of them | Never for this alone |
| Message broker for the queue | Purpose-built delivery, many consumers | The job could not share the transaction of the order without an outbox, and an outbox is a table in the database again (ADR-0004) | Several services, or thousands of jobs a second |

**How sure we are:** PostgreSQL alone and PostGIS were measured (BENCH-0001, BENCH-0003). Redis and the memory of the application were **not**: what follows comes from reading, from the documentation, and from calculation. Both would very likely write faster. We did not need it.

## Why not Redis for positions

1. **A search would often find only riders who are full.** Free places change with every offer, so they are in PostgreSQL, in the same transaction as the offer. Redis would return the nearest riders without knowing that. If 90 of 100 riders are busy, the chance that the nearest 10 are all busy is 0.9<sup>10</sup>, about 35 %; if 95 are, about 60 %. This assumes that each rider is busy independently of the others. In a real city busy riders stand at the same restaurants, so it is probably worse. One can ask for more riders, or also keep the free places in Redis, but then that copy can be wrong.
2. **PostgreSQL would still have to decide.** Two workers may get the same rider from Redis, so the place must be locked and checked in the database anyway. One statement becomes two steps on data that can disagree.
3. **"Offline after 60 seconds" would have to be built.** A GEO key is [a sorted set](https://redis.io/docs/latest/commands/geoadd/), and Redis has no command that lets a single member of one expire. It needs a second key with the last ping and something that cleans up. Here it is one condition in the search.
4. **One more system on one small machine:** memory, a limit, a password, and the question what happens when it is slow or away.

Others met the second point in a larger form: Shopify held reservations in Redis and the stock in MySQL, two systems that had to agree, and [moved the reservations into MySQL](https://shopify.engineering/scaling-inventory-reservations) with `SKIP LOCKED`, the same mechanism as here. That is a different task and a far larger shop, so it shows that the problem is real, not that Redis would fail here.

## Why not the memory of the application

This is the stronger alternative, and part of what we read recommends it for a single server. A few thousand positions need hardly any memory, and riders send them again within 5 seconds. It would also work safely, as long as PostgreSQL has the last word. It lost for these reasons:

1. **The same gap as with Redis.** The search needs distance **and** free place. Today one statement finds the nearest free rider and locks that row, so nothing can change in between.
2. **It is empty after every restart of the application,** so after every new version. For about 5 seconds dispatch would see only some riders and choose a far one, or none. The table survives that; it is emptied only when the database crashes (ADR-0006).
3. **A second application would not see the pings of the first.** Then all positions would have to be sent to both. Today a second one works without a change to dispatch.
4. **There is little to win.** The search takes about 2 ms with 5,000 riders and the target is one second. 500 pings a second cost the database about 26 ms of work in each second (BENCH-0001).

The price of our choice: every ping is a write over the network to a database, and the search reads all riders, so it grows with the fleet. Positions are reached only through one interface, `LocationStore`, so either store could be put behind it. Dispatch would then need the second step described above, which is more than exchanging one class.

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
- 2026-12-25: at the wish of the owner the reasons against Redis are written out, and the memory of the application is added as an option, with what was measured and what was only read or calculated. The decision is unchanged.
