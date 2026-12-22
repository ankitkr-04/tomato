---
id: SPEC-0001
title: Authentication, roles, validation and errors (M1)
type: spec
status: draft
visibility: public
summary: JWT authentication for four roles, input validation and one error format. Stub.
code: []
tests: []
related: [DOM-0001, SPEC-0008]
supersedes: []
superseded_by: []
---

# Goal and scope

Every request is made by a known customer, restaurant, rider or admin, sees only what that role may see, and gets errors in one format. Out of scope: password recovery, external identity providers.

# Contract

- `Authorization: Bearer <JWT>` with subject and role. Public endpoints: the payment webhook (signed instead), API documentation and health.
- One JSON error format for all failures, including authentication and unknown routes. Proposed: `application/problem+json` with a stable error code.

# Preconditions and validation

Coordinates in range, sizes bounded, unknown body fields ignored.

# Postconditions and state transitions

None.

# Invariants

DOM-0003 rule 4 (permitted roles).

# Failure and retry behaviour

Missing or invalid token: 401. Wrong role or another user's resource: 403 or 404 (to decide). Invalid input: 400. Errors never contain stack traces or SQL.

# Transactions and concurrency

None.

# Authorization and visibility

| Resource | Customer | Restaurant | Rider | Admin |
|---|---|---|---|---|
| Order | Own | Own | Assigned or offered | All |
| Rider location and offers | Only by tracking an own order | No | Own | All |

# Side effects and observability

Log authentication failures without tokens.

# Acceptance tests

Planned: each role against each endpoint; tampered, expired and wrong-algorithm tokens; the same error shape for 400, 401, 403, 404, 409 and 500.

# Open questions

- Whether a public login endpoint is needed besides the evaluation hook.
- Token lifetime.

# History

- 2026-12-22: drafted. Not approved.
