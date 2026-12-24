---
id: SPEC-0004
title: Dispatch and offers (M4)
type: spec
status: draft
visibility: public
summary: Offer READY orders to the nearest available rider, with a 30-second accept window and no double assignment. Stub.
code: []
tests: []
related: [ADR-0011, ADR-0014, ADR-0004, ADR-0005, ADR-0006, DOM-0002, DOM-0003, SPEC-0002, SPEC-0003]
supersedes: []
superseded_by: []
---

# Goal and scope

Within seconds of READY, the nearest eligible rider gets an offer, and unanswered offers move on. Out of scope for now: batching two orders and surge-aware assignment (see "Later").

# Contract

- `GET /api/riders/{id}/offers` returns `{"offers": [{"offer_id", "order_id"}]}` with open offers only.
- `POST /api/riders/{id}/offers/{offerId}/accept`: 200 on success or repeat by the same rider, 409 when expired or no longer available.

# Preconditions and validation

An eligible rider is online, within the radius, below capacity, and allowed by the re-offer rule (DOM-0002, rule 6).

**Radius:** 5 km at once, and 10 km when the order has waited 30 seconds. Never farther. Inside the radius the **nearest** rider is always taken, so a smaller start would not find a better rider: one who is 300 m away wins with 500 m and with 5 km. It would only let orders wait. In the evaluation data a rider and a restaurant can be 4 km apart, because both lie within 2 km of the same point. The radius grows with the waiting time of the order, not because riders are scarce. How the nearest is found: ADR-0014.

# Postconditions and state transitions

DOM-0002. On accept, the order records its rider and stays READY. The slot is released when the order is DELIVERED, CANCELLED or DELIVERY_FAILED.

# Invariants

DOM-0003 rules 1, 2, 3, 7, 8 and 9.

# Failure and retry behaviour

No eligible rider: retry with backoff. Worker crash: the transaction rolls back and the job is claimed again.

# Transactions and concurrency

Choosing a rider, reserving the slot, creating the offer and finishing the job is one short transaction. Lock order as in DOM-0003 rule 7.

# Authorization and visibility

A rider sees and accepts only their own offers.

# Side effects and observability

Measure time from READY to first offer, offers per order, and queue depth.

# Acceptance tests

Planned, with forced interleavings: two workers and one order; two orders and one free slot; accept against expiry; accept against cancellation. Planned load test: 100 riders and 300 orders in 2 minutes with no double assignment and no rider over capacity.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Radius 5 km, then 10 km | Start at 100 to 500 m and grow | A rider who becomes free close by a moment later may get the order | Orders wait although a rider is free; "within seconds" is the requirement | Riders are so many that most orders have one within 500 m |
| Radius 5 km, then 10 km | Up to 15 km | Fewer orders without a rider | About an hour on the road (15 km × 1.4 at 20 km/h); the food is cold | Areas with few riders |
| An offer ends after 30 seconds | A decline endpoint | The next rider is asked sooner | The brief has none | Version 2 with a rider app |
| All riders serve all restaurants | Only riders of the same evaluation call | Riders left from an earlier run cannot delay an order | They are offline after 60 seconds anyway; a rule only for tests changes what is tested | Such riders do delay a run |

# Later

Only when all mandatory parts work, and switched off without any effect on them:

- **Two orders for one rider:** same restaurant, not picked up yet, both sequences of delivery compared, the first customer at most 6 minutes later. Two separate offers, because an offer has one order. Preferred only while more orders wait than riders are free.
- **Surge:** waiting orders divided by free riders in an area. It switches the pairing on. No prices.

# Open questions

- The wait before asking a rider again. A configuration value (ADR-0011).

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-24: radius, offers list, decline, test riders and the later parts answered by the owner. The full contract is still to be written and approved.
