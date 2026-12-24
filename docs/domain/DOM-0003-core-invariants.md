---
id: DOM-0003
title: Core invariants and where they are enforced
type: domain
status: approved
visibility: public
summary: The ten rules that must hold under any interleaving, with the enforcing layer and the test for each.
code: [src/main/resources/db/migration/V2__orders.sql, src/main/resources/db/migration/V3__payments.sql, src/main/java/com/indiaai/tomato/orders/OrderService.java, src/main/java/com/indiaai/tomato/payments/PaymentService.java, src/main/java/com/indiaai/tomato/riders/PostgresLocationStore.java, src/main/resources/db/migration/V5__dispatch.sql, src/main/java/com/indiaai/tomato/dispatch/Dispatcher.java, src/main/java/com/indiaai/tomato/dispatch/OfferService.java, src/main/java/com/indiaai/tomato/dispatch/OrderDispatch.java]
tests: [src/test/java/com/indiaai/tomato/orders, src/test/java/com/indiaai/tomato/payments, src/test/java/com/indiaai/tomato/riders, src/test/java/com/indiaai/tomato/dispatch]
related: [ADR-0011, ADR-0002, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0008, ADR-0009, DOM-0001, DOM-0002]
supersedes: []
superseded_by: []
---

# Definitions

Offer states are defined in DOM-0002, order statuses in DOM-0001. **Load** is the number of capacity slots a rider currently has in use.

# Rules

1. An order has at most one live offer.
2. A rider's load never exceeds the rider's capacity.
3. Only the offered rider can accept, only while the offer is PENDING, only before expiry.
4. Orders change status only along legal transitions, by permitted roles.
5. The same customer and idempotency key create at most one order. The same key with a different body is rejected with 422.
6. A payment is applied at most once, and only from a genuine, fresh event whose amount equals the order total.
7. Locks are taken in the order job, order, offer, rider. A transaction never holds two rider rows.
8. The location store is advisory. PostgreSQL decides assignment, and a rider silent for more than 60 seconds is never offered an order.
9. An order without an available rider waits and is retried. It never fails for lack of riders.
10. A support answer states no fact that is absent from tool output.

# Enforcement

| Rule | Database | Transaction or lock | Application | Verifying test (planned for 10) |
|---|---|---|---|---|
| 1 | Partial unique index on `offers(order_id)` for PENDING and ACCEPTED | Order row lock | None | Two workers dispatch one order at a barrier; a direct insert fails (`DispatchRaceTests`) |
| 2 | `CHECK (load <= capacity)` | The rider is locked and checked for a free place in one query | Release on each ending path | Two orders race for the last slot (`DispatchRaceTests`); each ending path (`OfferTests`); audit after the load test (BENCH-0004) |
| 3 | None | Order and offer locked first, then a conditional update with `clock_timestamp()` | Rider from token | Late accept, wrong rider, repeated accept (`OfferTests`, `DispatchRaceTests`) |
| 4 | Table of legal pairs, checked by a trigger | Order row lock, conditional update on expected status | Role matrix | Full transition matrix (`OrderStatusTests`) |
| 5 | Unique (customer, key) | Key and order in one row | Stored request body compared | Parallel identical requests; changed body (`OrderCreationTests`) |
| 6 | Unique event ID, and one counting payment per order | Order row lock; event and order in one transaction | HMAC, 300 s window, amount check | Forged, stale, wrong amount, parallel duplicate (`PaymentTests`) |
| 7 | Deadlock detection as a backstop only | Fixed order, `FOR NO KEY UPDATE` on parents | Review | Opposing flows (accept, cancel, expire) without deadlock; four workers competing for the same riders (`DispatchRaceTests`) |
| 8 | None | Freshness in the rider query | None | Rider with a 61-second-old ping: not found by the search (`NearestRiderTests`), which is the only way to an offer |
| 9 | Job row remains | Due again after a configurable delay | None | No riders, then one comes online (`OfferTests`) |
| 10 | None | None | Output check, template fallback | Stubbed model that invents a status |

# Failure and concurrency considerations

- Rule 7 shapes the accept flow. The request names an offer, but the order must be locked before the offer is updated. So: read the offer's order ID without a lock, lock the order, lock the offer, then update the offer conditionally (DOM-0002 explains why the offer is locked by its own statement). Updating the offer first would reverse the order and could deadlock with cancellation.
- Trying riders one after another inside one transaction breaks rule 7. If the conditional update has to wait for another transaction and then matches no row, PostgreSQL still keeps the lock on that rider until the transaction ends (verified on PostgreSQL 19.0, READ COMMITTED). Moving on to a second rider would then hold two rider rows, and two workers could deadlock. So the worker selects the nearest eligible rider with `FOR NO KEY UPDATE SKIP LOCKED LIMIT 1` and reserves that one. If nothing is free, it ends the transaction and reschedules. Checked on PostgreSQL 19.0: the query also passes over a rider who became full after it had started.
- For the same reason, ending an offer and making the next one are two transactions: they concern two riders.
- `SKIP LOCKED` may pass over the nearest rider while another dispatch holds that row for a few milliseconds. This trades strict "nearest" for freedom from deadlock.
- With 100 riders of capacity 2 there are 200 slots. A burst of 300 orders depends on rule 9.

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-23: enforcement of rules 4 and 5 aligned with the proposed SPEC-0002; the rules are unchanged.
- 2026-12-24: enforcement of rule 6 described as proposed in SPEC-0006.
- 2026-12-24: the answer to repeated payment events is settled in SPEC-0006.
- 2026-12-24: enforcement of rules 7 and 9 aligned with SPEC-0004; the rules are unchanged. Approved by the owner with SPEC-0004.
- 2026-12-24: rules 1, 2, 3, 7, 8 and 9 implemented and tested with SPEC-0004. The enforcement of rule 2 is described as built; the rules are unchanged.
