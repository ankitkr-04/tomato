---
id: ADR-0005
title: Reserve rider capacity when an offer is made
type: adr
status: approved
visibility: public
summary: An offer takes one capacity slot immediately through a materialised load counter, released on expiry, decline, cancellation or delivery.
code: [src/main/resources/db/migration/V5__dispatch.sql, src/main/java/com/indiaai/tomato/riders/RiderPlaces.java, src/main/java/com/indiaai/tomato/riders/PostgresLocationStore.java, src/main/java/com/indiaai/tomato/dispatch/OrderDispatch.java, src/main/java/com/indiaai/tomato/dispatch/Dispatcher.java]
tests: [src/test/java/com/indiaai/tomato/dispatch/DispatchRaceTests.java, src/test/java/com/indiaai/tomato/dispatch/OfferTests.java]
related: [ADR-0004, DOM-0002, DOM-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Context

A rider may carry only `capacity` orders. Several orders can be dispatched to the same nearby rider at once, and counting existing orders before inserting is unsafe: two transactions can both count one and both insert.

# Decision

We keep a `load` counter on the rider row, with `CHECK (load <= capacity)`. Creating an offer runs a conditional update that adds one only while `load < capacity`. The worker reserves one rider per transaction and never holds two rider rows (DOM-0003, rule 7). Accepting an offer does not change the load; expiry, decline, cancellation, delivery and a failed delivery each release the slot exactly once.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Reserve on accept | Riders can see more offers than they have slots | An accept can fail for a rider who did everything right |
| Count rows on each dispatch | No counter to maintain | Write skew under READ COMMITTED and REPEATABLE READ |
| SERIALIZABLE isolation | No counter needed | PostgreSQL then watches what each transaction has read, and [reading a whole table always counts as the whole table](https://www.postgresql.org/docs/19/transaction-iso.html). Our search reads all positions, so two dispatches for different riders could abort each other and would have to be repeated. Not measured |

# Consequences

- An accept in time never fails for lack of capacity.
- Unanswered offers occupy slots for up to 30 seconds. With 100 riders of capacity 2 there are 200 slots, so 300 orders in two minutes must queue for slots.
- Every path that ends an offer or order must release the slot once. A missed release loses capacity; a double release breaks the limit.

# Enforcement and verification

- The database check constraint is the last line of defence.
- Two dispatches race for a rider's last slot and exactly one wins (`DispatchRaceTests`).
- Every ending releases one slot (`OfferTests`).
- After a load test, `load` equals each rider's PENDING offers plus accepted orders not yet delivered, and no rider was above capacity at any moment (BENCH-0004).

# Open questions

None.

# History

- 2026-12-22: proposed.
- 2026-12-22: approved by the owner for the first version: the slot is reserved at offer time. The dispatch implementation still needs its own approved contract and test plan.
- 2026-12-23: a failed delivery added to the endings that release the slot (ADR-0013). The decision is unchanged.
- 2026-12-24: implemented. The row is locked first and checked for a free slot in the same query, so the update itself needs no condition; the decision is unchanged.
- 2026-12-25: the reason against SERIALIZABLE written out. The decision is unchanged.
