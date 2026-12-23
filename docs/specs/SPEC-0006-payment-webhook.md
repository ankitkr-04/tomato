---
id: SPEC-0006
title: Payment webhook (M6)
type: spec
status: draft
visibility: public
summary: Verify and apply signed payment events exactly once; an order is accepted only after payment. Stub.
code: []
tests: []
related: [ADR-0011, ADR-0013, ADR-0008, DOM-0001, DOM-0003]
supersedes: []
superseded_by: []
---

# Goal and scope

Genuine payments accept the order once; forged or replayed events change nothing. Out of scope: refunds, real providers.

# Contract

`POST /api/payments/webhook`

- Body: `{"id", "type": "payment.succeeded", "data": {"order_id", "amount"}}`
- Header: `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`

The secret comes from configuration.

# Preconditions and validation

Valid signature, compared in constant time; timestamp within 300 seconds; known order; amount equal to its total.

# Postconditions and state transitions

Payment recorded and order PLACED to ACCEPTED, together. If the order was cancelled meanwhile, the payment is recorded, the order stays CANCELLED and gets `refund_due` (ADR-0013); the answer is 200.

# Invariants

DOM-0003 rule 6.

# Failure and retry behaviour

Bad signature or stale timestamp: rejected (proposed 401). Duplicate event ID: no change (proposed 200). Wrong amount or unknown order: rejected. Unknown event type: acknowledged and ignored (proposed).

# Transactions and concurrency

One transaction. Parallel duplicates are decided by the unique event ID.

# Authorization and visibility

The signature replaces the JWT.

# Side effects and observability

Log event ID and outcome, never the secret or signature.

# Acceptance tests

Planned: valid, forged, altered body, missing or malformed header, stale, duplicate in sequence and in parallel, wrong amount, cancelled order.

# Open questions

- Response to a duplicate event.
- Whether an event with a new ID for an already paid order is accepted as a no-op.

# History

- 2026-12-22: drafted. Not approved.
