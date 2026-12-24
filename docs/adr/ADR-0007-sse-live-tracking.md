---
id: ADR-0007
title: Server-Sent Events for live tracking
type: adr
status: proposed
visibility: public
summary: Stream order status, rider position and ETA over SSE, with subscribe-then-snapshot and bounded buffers per subscriber.
code: []
tests: []
related: [ADR-0001, SPEC-0005]
supersedes: []
superseded_by: []
---

# Context

Customers watch an order live. Data flows only from server to client. A slow client must not slow the others, and nothing may be missed between loading the state and joining the stream.

# Decision

We propose SSE on `GET /api/orders/{id}/track`. The server registers the subscriber first and then sends a snapshot, so no event falls in between. Each subscriber has a bounded buffer in which a newer position replaces an unsent older one, while status changes are never dropped. Heartbeats detect dead connections, and shutdown closes streams cleanly.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| WebSocket | Two-way | Not needed; more protocol and authentication handling |
| Client polling | Simplest | Not realtime |

# Consequences

- Works with plain HTTP tools and reconnects natively in browsers.
- Subscribers live in one process. Several application instances would need a shared notification channel.
- The reverse proxy must not buffer the stream.

# Enforcement and verification

- Planned: an event published between subscribe and snapshot is delivered.
- Planned: a subscriber that stops reading does not delay others or grow memory without limit.

# Open questions

None. Browsers cannot send the header with `EventSource`; they use `fetch`. A ticket for one use would be the addition for a frontend.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: the owner agreed to use only the `Authorization` header. Not approved yet.
