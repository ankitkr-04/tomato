---
id: ADR-0007
title: Server-Sent Events for live tracking
type: adr
status: approved
visibility: public
summary: Stream order status, rider position and ETA over SSE. One reader fetches the state of all watched orders once a second, so nothing can be missed and no buffer can grow.
code: [src/main/java/com/indiaai/tomato/tracking]
tests: [src/test/java/com/indiaai/tomato/tracking]
related: [ADR-0001, BENCH-0006, SPEC-0005]
supersedes: []
superseded_by: []
---

# Context

Customers watch an order live. Data flows only from server to client. A slow client must not slow the others, and nothing may be missed between loading the state and joining the stream.

# Decision

SSE on `GET /api/orders/{id}/track`. Once a second one thread reads the state of all orders that somebody watches, and each stream sends what is newer than its last event. So nothing can fall between loading the state and joining the stream, and no stream needs a buffer. A client that does not read is disconnected. Heartbeats detect dead connections, and shutdown closes streams cleanly. Details in SPEC-0005.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| WebSocket | Two-way | Not needed; more protocol and authentication handling |
| Client polling | Simplest | Not realtime |
| SSE, with every change pushed by the code that makes it | About half a second faster | Needs a subscription before the snapshot, a buffer for each stream and a call in every place that changes something. This was the first version of this proposal |

# Consequences

- Works with plain HTTP tools and reconnects natively in browsers.
- A change arrives after half a second on average, at most about one second. Positions come only every five seconds.
- Streams live in one process, but each process reads the state itself, so several instances would work without a shared channel.
- The reverse proxy must not buffer the stream.

# Enforcement and verification

- A status change while the stream opens is delivered (`TrackingTests`).
- A client that stops reading delays nobody and is cut off (`TrackingLimitsTests`). Each stream keeps one state, so its memory cannot grow.
- 300 and 2,000 streams: BENCH-0006.

# Open questions

None. Browsers cannot send the header with `EventSource`; they use `fetch`. A ticket for one use would be the addition for a frontend.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: the owner agreed to use only the `Authorization` header. Not approved yet.
- 2026-12-24: reading once a second instead of pushing proposed, with SPEC-0005. Not approved yet.
- 2026-12-24: approved by the owner with SPEC-0005.
