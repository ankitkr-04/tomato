---
id: DOM-0001
title: Order state machine
type: domain
status: approved
visibility: public
summary: Legal order statuses and transitions, who may trigger them, and the cancellation rules.
code: [src/main/java/com/indiaai/tomato/orders/OrderTransitions.java, src/main/java/com/indiaai/tomato/orders/OrderService.java, src/main/resources/db/migration/V2__orders.sql]
tests: [src/test/java/com/indiaai/tomato/orders/OrderStatusTests.java, src/test/java/com/indiaai/tomato/orders/OrderDatabaseTests.java]
related: [ADR-0011, ADR-0013, DOM-0002, DOM-0003, SPEC-0001, SPEC-0002, SPEC-0006, ADR-0016]
supersedes: []
superseded_by: []
---

# Definitions

- **PLACED:** created, not yet paid.
- **ACCEPTED:** payment succeeded; the restaurant is preparing the order.
- **READY:** food is ready; dispatch looks for a rider. The order stays READY after a rider accepts, until pickup.
- **PICKED_UP:** the assigned rider has the food.
- **DELIVERED:** the customer has the food.
- **CANCELLED:** ended before pickup.
- **DELIVERY_FAILED:** ended after pickup without a delivery, for example because the customer did not answer. An addition to the statuses of the brief (ADR-0013).
- **Terminal:** DELIVERED, CANCELLED and DELIVERY_FAILED.
- **Assigned rider:** the rider whose offer was accepted. This is data on the order, not a status.

# Rules

1. Only the transitions below are legal. Everything else is rejected with 409 and changes nothing.
2. Terminal statuses never change.
3. PICKED_UP, DELIVERED and DELIVERY_FAILED need an assigned rider. Among riders, only that rider may set them.
4. A transition writes the status and an event-log entry in the same transaction.
5. Only a verified payment moves an order to ACCEPTED. No caller can do it, not even an admin.
6. An order that ends early stores a reason, and marks a refund as due when it was paid and the customer did not cause the end (ADR-0013).

| From | To | May be done by | Effects |
|---|---|---|---|
| (none) | PLACED | Customer | Order stored with its idempotency key |
| PLACED | ACCEPTED | Verified payment only | Payment recorded |
| ACCEPTED | READY | The order's restaurant, admin | Dispatch job inserted |
| READY | PICKED_UP | Assigned rider, admin | None on load |
| PICKED_UP | DELIVERED | Assigned rider, admin | Rider slot released |
| PICKED_UP | DELIVERY_FAILED | Assigned rider, admin | Reason stored, refund marked if due. Rider slot released |
| PLACED | CANCELLED | The order's customer or restaurant, admin; the system after one hour without a payment (ADR-0016) | Reason stored, `NOT_PAID` for the system |
| ACCEPTED | CANCELLED | The order's customer or restaurant, admin | Reason stored, refund marked if due |
| READY | CANCELLED | Admin | Reason stored, refund marked if due. Live offer ended, slot released; the worker discards the job when it finds the order is no longer READY |

**Why cancelling gets harder:** before payment nothing is lost. After payment the restaurant is cooking, so a customer who cancels gets no money back. Once food is ready a rider may be on the way, so only an admin decides. After pickup nobody cancels; a delivery can only fail. ADR-0013 says who bears the loss, which options were rejected, and how to change these rules.

**Repeating the current status** changes nothing and writes no event. It answers 200 to a caller who may set that status, and 403 to others. For ACCEPTED these are the order's restaurant and an admin, so a restaurant may confirm an order that payment has already accepted.

# Enforcement

| Rule | Database | Transaction or lock | Application | Verifying test |
|---|---|---|---|---|
| 1, 2 | Table of legal pairs, checked by a trigger | Order row locked, then `UPDATE ... WHERE status = <expected>` | Transition table with roles | `OrderStatusTests`: every pair for every kind of caller. `OrderDatabaseTests`: direct SQL for every illegal pair |
| 3 | Check: these statuses need a rider | Same | Caller must be that rider | `OrderStatusTests`: a rider without this order gets 404. `OfferTests`: a rider with an open offer who has not accepted gets 409, because the order has no rider yet (SPEC-0002) |
| 4 | None | Same transaction | None | `OrderStatusTests`: a failure leaves neither |
| 5 | None | Same | No caller has this transition | `OrderStatusTests`: ACCEPTED requested by every kind of caller |
| 6 | Check: a reason exactly when the order ended early, a refund mark only then | Same statement as the status | `CancellationRules` | `CancellationRulesTests`: refund by status, caller and reason |

# Failure and concurrency considerations

- Two simultaneous transitions of one order: the second waits for the lock, sees the new status, and gets 409 if its change is no longer legal.
- Cancellation racing with a rider's accept: both lock the order first (DOM-0003, rule 7), so one sees the other's result.

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-22: owner reviewed the cancellation rows and found them mostly right; not a final approval.
- 2026-12-23: planned test for rule 3 aligned with SPEC-0001: an order the rider may not see answers 404.
- 2026-12-23: proposed with SPEC-0002: admin rights, nobody but a payment accepts an order, repeating a status is harmless, legal pairs also checked by the database. Not approved yet.
- 2026-12-23: approved by the owner, together with the reason, the refund mark and DELIVERY_FAILED (ADR-0013).
- 2026-12-24: pickup by an offered rider before accepting answers 409, not 403 as planned here before. Approved by the owner; it is what SPEC-0002 already said.
- 2026-12-25: the system cancels an order that is not paid within an hour (ADR-0016), approved by the owner. The legal pairs are unchanged.
