---
id: SPEC-0005
title: Live tracking and ETA (M5)
type: spec
status: draft
visibility: public
summary: Customers follow order status, rider position and an updating ETA over SSE. Stub.
code: []
tests: []
related: [ADR-0007, SPEC-0002, SPEC-0003]
supersedes: []
superseded_by: []
---

# Goal and scope

A customer sees status changes and rider movement as they happen. Out of scope: road routing with an external map service.

# Contract

`GET /api/orders/{id}/track` returns `text/event-stream`: a snapshot, then status, position and ETA events, with heartbeats. Event names and payloads are still to be defined.

Proposed ETA: straight-line distance × road factor ÷ average speed, plus remaining preparation time before pickup.

# Preconditions and validation

The order exists and the caller may see it.

# Postconditions and state transitions

The stream ends after a terminal status has been sent.

# Invariants

A position is shown only for the order's assigned rider.

# Failure and retry behaviour

After a reconnect the client gets a fresh snapshot, so missed events need no replay. With a stale position the ETA is marked as uncertain, not invented.

# Transactions and concurrency

Subscribe before reading the snapshot. No database transaction or connection is held while streaming.

# Authorization and visibility

The order's customer and admins. Restaurant and assigned rider: to decide.

# Side effects and observability

Count open streams and dropped positions.

# Acceptance tests

Planned: an event between subscribe and snapshot is not lost; ETA falls as the rider approaches; a slow reader does not affect others; another customer is refused.

# Open questions

- Token transport for browser clients, road factor and speed values.

# History

- 2026-12-22: drafted. Not approved.
