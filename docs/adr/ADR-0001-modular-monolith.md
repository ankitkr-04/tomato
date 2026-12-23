---
id: ADR-0001
title: One deployable modular monolith
type: adr
status: approved
visibility: public
summary: Build one Spring Boot deployable with clear internal modules instead of separate services.
code: [src/main/java/com/indiaai/tomato]
tests: []
related: [ADR-0011, ADR-0002, ADR-0004, ADR-0007]
supersedes: []
superseded_by: []
---

# Context

The system needs an order API, an asynchronous dispatch worker, location ingestion and a realtime gateway. One person builds it in about a week and it runs on one small host. "Asynchronous" must be real: dispatch never runs inside an HTTP request.

# Decision

We propose one deployable with the modules auth, orders, payments, dispatch, riders (including locations), tracking, support and evaluation hooks. Modules call each other through narrow public types. The dispatch worker runs in the same process, on its own threads, fed by a queue (ADR-0004).

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Separate services | Independent scaling and deployment | Network failure modes, distributed transactions and more operations, with no benefit at 50,000 orders a day |
| Monolith without module boundaries | Fastest start | Hard to review and explain; dispatch rules would leak everywhere |
| Packages by technical layer (`controller`, `service`, `repository`) | Familiar; all controllers in one folder | Every service and repository would have to be `public`, so any code could change a rider's load without holding the locks. By module, the compiler refuses that |

# Consequences

- One order, offer and rider change can share one database transaction.
- All parts restart together. Queue and state must therefore survive a restart, which they do in PostgreSQL.
- The worker could later become its own process, because the queue is already in the database.

# Enforcement and verification

- Planned: a test that fails when a module uses another module's internal package.
- Planned: a test that the request thread returns before any offer is created.

# Open questions

- Whether module boundaries are checked by a library or a small custom test.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-23: approved by the owner.
- 2026-12-23: packages by module confirmed by the owner; the alternative by layer recorded.
