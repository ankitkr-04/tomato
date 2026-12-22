---
id: SPEC-0003
title: Rider location ingestion (M3)
type: spec
status: draft
visibility: public
summary: Riders send a ping every 5 seconds; the latest position is stored and riders silent for 60 seconds count as offline. Stub.
code: []
tests: []
related: [ADR-0006, DOM-0003, SPEC-0004, SPEC-0005]
supersedes: []
superseded_by: []
---

# Goal and scope

Store the latest position cheaply and answer "which online riders are nearest". Out of scope: location history, route matching.

# Contract

`POST /api/riders/{id}/location` with coordinates. Proposed: accept `lat` and `lng` directly or inside `location`.

# Preconditions and validation

Latitude from -90 to 90, longitude from -180 to 180, finite numbers.

# Postconditions and state transitions

The rider is online for the next 60 seconds.

# Invariants

DOM-0003 rule 8.

# Failure and retry behaviour

A lost ping is not retried; the next one replaces it. After a database crash, positions return with the next pings.

# Transactions and concurrency

One statement per ping, never touching the rider's capacity row.

# Authorization and visibility

Only the rider named in the path.

# Side effects and observability

Active subscribers of the rider's orders receive the new position (SPEC-0005).

# Acceptance tests

Planned: freshness at 59 and 61 seconds using past timestamps; nearest-rider order; pings continue while the rider's capacity row is locked.

# Open questions

- Whether a client timestamp is accepted.

# History

- 2026-12-22: drafted. Not approved.
