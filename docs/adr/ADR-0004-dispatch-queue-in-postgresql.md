---
id: ADR-0004
title: Dispatch queue in PostgreSQL with SKIP LOCKED
type: adr
status: approved
visibility: public
summary: One job row per waiting order, claimed with FOR UPDATE SKIP LOCKED; each step of a job is one short transaction.
code: [src/main/java/com/indiaai/tomato/dispatch/Dispatcher.java, src/main/java/com/indiaai/tomato/dispatch/DispatchWorkers.java, src/main/java/com/indiaai/tomato/dispatch/JobRepository.java, src/main/resources/db/migration/V5__dispatch.sql]
tests: [src/test/java/com/indiaai/tomato/dispatch/DispatchRaceTests.java, src/test/java/com/indiaai/tomato/dispatch/DispatchWorkersTests.java]
related: [ADR-0002, ADR-0005, DOM-0002, DOM-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Context

When an order becomes READY, a worker must offer it to a rider within seconds, outside the HTTP request, and must survive a crash. Creating an offer calls no external system: riders fetch offers by polling.

# Decision

There is a job table. The transaction that makes an order READY also inserts its dispatch job. Workers claim due jobs with `FOR UPDATE SKIP LOCKED`, choose a rider, create the offer and reschedule the job, all in one short transaction. With no rider available, the job is due again after a configurable delay (SPEC-0004) and never fails for that reason.

An order has one job, which lives until a rider has accepted or the order has ended. After an offer the job is due when the offer ends, so the same job also handles the expiry. Accepting and cancelling do not touch the job, because they lock the order first and the job comes before the order in the lock order. The worker removes the job when it is next due.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| In-memory queue | Simple and fast | Jobs vanish on restart |
| Lease column plus a reaper | Allows long-running jobs | Unneeded: the work is a few statements, and a crash rolls the claim back |
| External broker (RabbitMQ, Kafka) | Many consumers, thousands of jobs a second | The job could not be saved in the transaction of the order without an outbox, which is a table again (ADR-0002). An offer also needs a timer of 30 seconds and orders without a rider a growing wait. Here both are one column, `due_at` |
| A separate job for each expiry | Each job does one thing | Two workers would compete for one offer |
| `LISTEN/NOTIFY` to wake the workers | Starts milliseconds after READY | [A signal reaches only sessions that listen at that moment](https://www.postgresql.org/docs/19/libpq-notify.html), so it is lost on a reconnect and regular polling is needed anyway |

# Consequences

- A crash at any point leaves either the old state or the complete new state.
- Workers poll, so there is a small delay. The interval is 200 ms, so an order waits 100 ms on average.
- Dead rows build up in the job table, so it needs aggressive vacuuming.
- Holding the job lock while locking an order means the job must come first in the lock order everywhere (DOM-0003, rule 7).

# Enforcement and verification

- Two workers held at a barrier make one offer for one order; four workers at once fill every place exactly once (`DispatchRaceTests`).
- A step that fails after the offer is inserted leaves no offer, no load change and a job that is due again; a broken job does not hold up the others (`DispatchRaceTests`).
- Under load: BENCH-0004.

# Open questions

None. Poll interval, retry delay and number of workers are settings (SPEC-0004).

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: one job per order for offers and expiry, and configurable delays, with SPEC-0004. Approved by the owner on 2026-12-24.
- 2026-12-24: implemented. The decision is unchanged.
- 2026-12-25: reasons against a broker and `LISTEN/NOTIFY` written out. The decision is unchanged.
