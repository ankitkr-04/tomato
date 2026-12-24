---
id: ADR-0003
title: Plain SQL with JdbcClient and explicit transactions
type: adr
status: approved
visibility: public
summary: Use Spring JdbcClient, records and TransactionTemplate instead of JPA and proxy-based transactions, so that locks and transaction boundaries are visible in code.
code: [src/main/java/com/indiaai/tomato/auth/AccountRepository.java, src/main/java/com/indiaai/tomato/auth/AccountService.java, src/main/java/com/indiaai/tomato/evaluation/ActorService.java, src/main/java/com/indiaai/tomato/orders/OrderRepository.java, src/main/java/com/indiaai/tomato/orders/OrderService.java, src/main/java/com/indiaai/tomato/payments/PaymentRepository.java, src/main/java/com/indiaai/tomato/payments/PaymentService.java, src/main/resources/db/migration/V1__accounts.sql, src/main/resources/db/migration/V2__orders.sql, src/main/resources/db/migration/V3__payments.sql]
tests: [src/test/java/com/indiaai/tomato/auth/UserCreationTests.java, src/test/java/com/indiaai/tomato/orders, src/test/java/com/indiaai/tomato/payments]
related: [ADR-0002, ADR-0004, DOM-0003]
supersedes: []
superseded_by: []
---

# Context

Correctness depends on exact SQL: conditional updates, partial unique indexes, `SKIP LOCKED` and a fixed lock order. A reader must see where a transaction starts and ends.

# Decision

We propose Spring `JdbcClient` with Java records, Flyway migrations, and explicit `TransactionTemplate` in the dispatch, accept and webhook flows. No JPA or Hibernate. No database transaction stays open across HTTP, LLM or streaming I/O.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| JPA/Hibernate | Less mapping code | Flush timing, dirty checking and caching hide the statements and locks that matter |
| `@Query(nativeQuery = true)` of Spring Data JPA | SQL above an empty method, results mapped automatically | The database gets the same SQL, so nothing is faster. But it needs all of Hibernate behind it, and a changing statement (`@Modifying`) returns only a count, while ours return rows (`INSERT ... RETURNING`) |
| `@Query` with JPQL (`nativeQuery = false`) | Checked at startup, independent of the database | Does not know `ON CONFLICT ... DO SELECT` or `SKIP LOCKED` |
| `@Transactional` everywhere | Concise | Silently does nothing on self-invocation; the boundary is easy to widen around I/O by accident |
| jOOQ | Type-safe SQL | Code generation adds a build step for a small schema |

# Consequences

- More hand-written mapping, and SQL errors appear in tests rather than at compile time.
- Every important statement can be read, explained and run by hand.

# Enforcement and verification

- Planned: every SQL statement is exercised by an integration test on PostgreSQL 19.
- Review rule: no network call inside a `TransactionTemplate` callback.

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-23: approved by the owner.
- 2026-12-24: two alternatives added, because the owner asked about `@Query`. The decision is unchanged.
