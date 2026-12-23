---
id: DOM-0001
title: Order state machine
type: domain
status: proposed
visibility: public
summary: Legal order statuses and transitions, who may trigger them, and proposed cancellation rules.
code: []
tests: []
related: [ADR-0011, DOM-0002, DOM-0003, SPEC-0001, SPEC-0002, SPEC-0006]
supersedes: []
superseded_by: []
---

# Definitions

- **PLACED:** created, not yet paid.
- **ACCEPTED:** payment succeeded; the restaurant is preparing the order.
- **READY:** food is ready; dispatch looks for a rider. The order stays READY after a rider accepts, until pickup.
- **PICKED_UP:** the assigned rider has the food.
- **DELIVERED**, **CANCELLED:** terminal.
- **Assigned rider:** the rider whose offer was accepted. This is data on the order, not a status.

# Rules

1. Only the transitions below are legal. Everything else is rejected with 409 and changes nothing.
2. Terminal statuses never change.
3. PICKED_UP needs an assigned rider, and only that rider may set PICKED_UP or DELIVERED.
4. A transition writes the status and an event-log entry in the same transaction.

| From | To | Triggered by | Effects |
|---|---|---|---|
| (none) | PLACED | Customer | Order stored with its idempotency key |
| PLACED | ACCEPTED | Verified payment | Payment recorded |
| ACCEPTED | READY | The order's restaurant | Dispatch job inserted |
| READY | PICKED_UP | Assigned rider | None on load |
| PICKED_UP | DELIVERED | Assigned rider | Rider slot released |
| PLACED | CANCELLED | Customer, restaurant (proposed) | None |
| ACCEPTED | CANCELLED | Restaurant (proposed) | Refund question |
| READY | CANCELLED | Admin (proposed) | Live offer ended, slot released; the worker discards the job when it finds the order is no longer READY |

An admin may perform any legal transition (proposed), but never an illegal one.

# Enforcement

| Rule | Database | Transaction or lock | Application | Verifying test |
|---|---|---|---|---|
| 1, 2 | Status check constraint; allowed-transitions table or trigger (proposal) | `UPDATE ... WHERE status = <expected>` | Role matrix | Planned: every from/to pair, legal and illegal |
| 3 | None | Conditional update includes the assigned rider | Caller must be that rider | Planned: a rider without this order gets 404, an offered but unassigned rider 403 (SPEC-0001) |
| 4 | None | Same transaction | None | Planned: abort leaves neither |

# Failure and concurrency considerations

- Two simultaneous transitions from the same status: exactly one update matches, the other gets 409.
- Cancellation racing with a rider's accept: both lock the order first (DOM-0003, rule 7), so one sees the other's result.

# Open questions

- The cancellation rows are the working rules for the first version; details may still change. They live in one transition table (ADR-0011).
- What repeating the current status returns: a harmless 200 or 409.
- Refund behaviour when a paid order is cancelled.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-22: owner reviewed the cancellation rows and found them mostly right; not a final approval.
- 2026-12-23: planned test for rule 3 aligned with SPEC-0001: an order the rider may not see answers 404.
