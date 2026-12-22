---
id: SPEC-0002
title: Orders: creation, status and reading (M2)
type: spec
status: draft
visibility: public
summary: Idempotent order creation, status changes and the order JSON. Stub.
code: []
tests: []
related: [DOM-0001, DOM-0003, SPEC-0001, SPEC-0004, SPEC-0006]
supersedes: []
superseded_by: []
---

# Goal and scope

Customers create orders exactly once, and permitted actors move them through legal statuses. Out of scope: menus, pricing rules, editing an order.

# Contract

- `POST /api/orders` with an `Idempotency-Key` header. Returns the order.
- `POST /api/orders/{id}/status` with the target status.
- `GET /api/orders/{id}`. The JSON contains at least `id`, `status` and `total`. Proposed addition: `rider_id`.

# Preconditions and validation

The brief does not define the request bodies. Proposed: accept unknown fields, accept coordinates as `lat` and `lng` or inside `location`, and use the customer's stored location and a default total when they are missing.

# Postconditions and state transitions

DOM-0001. A new order is PLACED.

# Invariants

DOM-0003 rules 4 and 5.

# Failure and retry behaviour

- Same key, same body: the original order. Same key, different body: 422. Missing key: 400 (proposed).
- Illegal transition: 409, nothing changes.

# Transactions and concurrency

The idempotency key and order are inserted in one transaction. Parallel requests with one key must return one order. The change to READY also inserts the dispatch job.

# Authorization and visibility

SPEC-0001 and the role column in DOM-0001.

# Side effects and observability

Each change appends to the event log, which feeds tracking.

# Acceptance tests

Planned: parallel creation with one key; changed body; the full transition matrix by role.

# Open questions

- Request bodies, default total, and how long a key stays valid.
- Status code for a replayed creation: 200 or 201.

# History

- 2026-12-22: drafted. Not approved.
