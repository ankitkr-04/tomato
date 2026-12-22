---
id: ADR-0004
title: Dispatch queue in PostgreSQL with SKIP LOCKED
type: adr
status: proposed
visibility: public
summary: Dispatch jobs are rows claimed with FOR UPDATE SKIP LOCKED; claiming, offering and completing a job happen in one short transaction.
code: []
tests: []
related: [ADR-0002, ADR-0005, DOM-0002, DOM-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Context

When an order becomes READY, a worker must offer it to a rider within seconds, outside the HTTP request, and must survive a crash. Creating an offer calls no external system: riders fetch offers by polling.

# Decision

We propose a job table. The transaction that makes an order READY also inserts its dispatch job. Workers claim due jobs with `FOR UPDATE SKIP LOCKED`, choose a rider, create the offer and finish or reschedule the job, all in one short transaction. With no rider available, the job is rescheduled with backoff and never fails for that reason. Offer expiry is a due job as well.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| In-memory queue | Simple and fast | Jobs vanish on restart |
| Lease column plus a reaper | Allows long-running jobs | Unneeded: the work is a few statements, and a crash rolls the claim back |
| External broker | Scales further | See ADR-0002 |

# Consequences

- A crash at any point leaves either the old state or the complete new state.
- Workers poll, so there is a small delay. The interval must stay well under a second.
- Dead rows build up in the job table, so it needs aggressive vacuuming.
- Holding the job lock while locking an order means the job must come first in the lock order everywhere (DOM-0003, rule 7).

# Enforcement and verification

- Planned: two workers held at a barrier claim different jobs.
- Planned: a transaction aborted after the offer insert leaves no offer, no load change and a claimable job.

# Open questions

- Poll interval, backoff steps and worker count.

# History

- 2026-12-22: proposed. Not approved.
