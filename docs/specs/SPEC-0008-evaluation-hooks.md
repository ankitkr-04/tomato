---
id: SPEC-0008
title: Evaluation test hooks
type: spec
status: draft
visibility: public
summary: Exact contract of the endpoints and fields that automated tests rely on. Stub.
code: []
tests: []
related: [SPEC-0001, SPEC-0002, SPEC-0004, SPEC-0006]
supersedes: []
superseded_by: []
---

# Goal and scope

Automated tests can create actors and drive the system. These shapes are fixed by the brief and must not change.

# Contract

- `POST /api/eval/actors` with `{"riders": n, "restaurants": n, "customers": n, "near": {"lat", "lng"}, "rider_capacity": 2}` returns `{"riders": [{"id", "token", "capacity"}], "restaurants": [{"id", "token"}], "customers": [{"id", "token"}]}`.
- `GET /api/riders/{id}/offers` returns `{"offers": [{"offer_id", "order_id"}]}`.
- Payment webhook as in SPEC-0006, with the webhook secret taken from deployment configuration.
- Order JSON includes `id`, `status` and `total`.

# Preconditions and validation

Counts are bounded. `near` places the actors.

# Postconditions and state transitions

Actors exist and their tokens work at once. Whether riders start with a fresh position is open.

# Invariants

Created actors obey the same rules as any other user.

# Failure and retry behaviour

Not idempotent: each call creates new actors. When disabled, the endpoint behaves as if it did not exist.

# Transactions and concurrency

One call creates all actors or none.

# Authorization and visibility

`/api/eval/actors` issues tokens without authentication, so it is **off by default** and enabled only by an environment flag.

# Side effects and observability

Log a warning at startup when the hook is enabled.

# Acceptance tests

Planned: exact JSON field names; 404 with the flag off; 100 riders in one call; returned tokens work on every endpoint of their role.

# Open questions

- Whether seeded riders count as online before their first ping.
- Whether omitted fields such as `rider_capacity` get defaults.

# History

- 2026-12-22: drafted. Not approved.
