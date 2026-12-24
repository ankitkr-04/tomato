---
id: ADR-0008
title: Process payment webhooks synchronously and idempotently
type: adr
status: proposed
visibility: public
summary: Verify the signature over the raw body, then record the event, payment and order acceptance in one transaction before answering.
code: []
tests: []
related: [ADR-0011, DOM-0001, DOM-0003, SPEC-0006]
supersedes: []
superseded_by: []
---

# Context

A mock provider posts signed events. Forged and replayed events must have no effect, and an order may be accepted only after payment succeeds. Providers retry when they get no success response.

# Decision

We propose to verify the HMAC-SHA256 signature over `<t>.<raw body>` in constant time, require the timestamp to be within 300 seconds, and then, in one transaction, lock the order, check the amount against its total, record the event under its unique ID and move the order from PLACED to ACCEPTED. The order is locked first, as in every other flow (DOM-0003 rule 7). The response is sent after commit. A repeated event ID changes nothing.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Store the event and process it later | Fast response | The order could still look unpaid after a 200; no slow work justifies it |
| Payment only unlocks a restaurant's own accept | Models the restaurant's choice | An extra step the brief does not clearly ask for |
| Verify the re-serialised JSON | Simpler controller | Any change in formatting breaks the signature |

# Consequences

- After a 200 response the order is visibly accepted.
- The controller must read the raw bytes before JSON parsing.
- A valid event for a cancelled order is recorded and marked as a refund that is due (ADR-0013).

# Enforcement and verification

- Unique constraint on the event ID.
- Planned: forged signature, altered body, stale timestamp, wrong amount, and the same event sent twice in parallel.

# Open questions

Both choices below may be revised, so each has a single home (ADR-0011):

- A duplicate event returns 200 without effect.
- The webhook itself accepts the order.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: the order of the steps corrected to match SPEC-0006: lock the order, then record the event. Not approved yet.
