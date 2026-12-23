---
id: SPEC-0004
title: Dispatch and offers (M4)
type: spec
status: draft
visibility: public
summary: Offer READY orders to the nearest available rider, with a 30-second accept window and no double assignment. Stub.
code: []
tests: []
related: [ADR-0011, ADR-0004, ADR-0005, ADR-0006, DOM-0002, DOM-0003, SPEC-0002, SPEC-0003]
supersedes: []
superseded_by: []
---

# Goal and scope

Within seconds of READY, the nearest eligible rider gets an offer, and unanswered offers move on. Out of scope for now: batching two orders and surge-aware assignment.

# Contract

- `GET /api/riders/{id}/offers` returns `{"offers": [{"offer_id", "order_id"}]}` with open offers only.
- `POST /api/riders/{id}/offers/{offerId}/accept`: 200 on success or repeat by the same rider, 409 when expired or no longer available.

# Preconditions and validation

An eligible rider is online, within the radius, below capacity, and allowed by the re-offer rule (DOM-0002, rule 6). Proposed radius: 5 km, growing with each retry.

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

# Open questions

- Radius, growth steps and the wait before asking a rider again. All are configuration values (ADR-0011).

# History

- 2026-12-22: drafted. Not approved.
