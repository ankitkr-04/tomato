---
id: SPEC-0003
title: Rider location ingestion (M3)
type: spec
status: approved
visibility: public
summary: Riders send a ping every 5 seconds; the latest position is stored, riders silent for 60 seconds count as offline, and the nearest online rider can be found.
code: [src/main/java/com/indiaai/tomato/riders, src/main/resources/db/migration/V4__rider_locations.sql, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/riders, src/test/java/com/indiaai/tomato/evaluation/ActorHookTests.java, src/test/java/com/indiaai/tomato/AccessMatrixTests.java]
related: [BENCH-0003, ADR-0002, ADR-0006, ADR-0011, ADR-0014, DOM-0003, SPEC-0001, SPEC-0004, SPEC-0005, SPEC-0008]
supersedes: []
superseded_by: []
---

# Goal and scope

Store the latest position of each rider cheaply, and answer "which online riders are nearest to this point?".

In scope: the ping endpoint, the table, online and offline, the search by distance, the first position of test riders.

Out of scope: free places, offers and locks (SPEC-0004), showing positions to customers (SPEC-0005), location history, road routes, a limit on the number of pings.

# Contract

`POST /api/riders/{id}/location`, path fixed by the brief. The body is ours:

| Field | Rule | When missing |
|---|---|---|
| `lat`, `lng` | -90 to 90, -180 to 180 | 400, unless `location` is there |
| `location` | `{"lat", "lng"}`, the same limits. Counts if both forms are sent | `lat` and `lng` are used |
| `recorded_at` | Time of the phone, ISO 8601 with offset, such as `2026-12-24T19:00:00+05:30` | The ping counts as new |

Other fields are ignored.

Success is always 200 with `{"result": "..."}`, in the form of SPEC-0006:

| `result` | When | Effect |
|---|---|---|
| `STORED` | Normal ping | Position replaced, rider online for 60 seconds |
| `OUTDATED` | The phone recorded it before the position we have | None |

## Refusals

| Status | `code` | When |
|---|---|---|
| 401 | `UNAUTHENTICATED` | No valid token |
| 403 | `FORBIDDEN` | Not a rider, or the ID in the path is not the caller's own |
| 400 | `MALFORMED_REQUEST`, `VALIDATION_FAILED` | Broken JSON, coordinate missing or out of range, unreadable time |

The answer for a foreign ID is the same whether that rider exists or not, so it tells nothing.

# Postconditions and state transitions

- One row per rider: the latest position, the time of the phone if sent, the time we received it.
- **Online** means: received at most 60 seconds ago, by the clock of the database, judged at the moment of reading. Nothing is stored as "offline", and no job is needed. The 60 seconds are a setting.
- A rider without a row is offline.
- Riders from the evaluation hook get a random position near `near` in the same transaction that creates them (SPEC-0008). It counts as their first ping.

## Which of two pings is newer

The time of the phone is compared **only** when both pings carry one and the stored one is at most 60 seconds old. In every other case the ping that arrives later wins.

Without the second condition, a phone whose clock was once an hour ahead would be ignored for an hour after its clock is corrected. With it, the rider is back after at most 60 seconds.

# The search

Given a point, a radius and riders to leave out, the store returns the nearest online rider with a free place inside the circle, with the distance, and locks that rider for dispatch (SPEC-0004). Method: ADR-0014. It has no endpoint.

# Invariants

DOM-0003 rule 8: positions only suggest a rider. They never decide an assignment.

# Failure and retry behaviour

| Situation | Result |
|---|---|
| A ping is lost | The next one replaces it |
| The same ping arrives twice | Stored twice, same result |
| Buffered pings arrive late and in any order | The newest one stays |
| The database crashes | The table is empty; riders are back with their next ping, within about 5 seconds |
| Normal restart | Positions are kept; old ones count as offline |

# Transactions and concurrency

One statement per ping: insert, or update if the rider has a row. Two pings of one rider run one after the other. A ping never waits for dispatch, because it does not touch the row with the rider's capacity.

## Table

Migration V4, `rider_locations`: rider (primary key, reference to `riders`), `lat`, `lng`, `recorded_at` (may be empty), `received_at`. Unlogged, `fillfactor` 50 as measured in BENCH-0001, limits of the coordinates as constraints, no further index. The migration adds one empty table and changes no existing data.

# Authorization and visibility

Only a rider, only for the own ID. Restaurants, customers and admins get 403. No endpoint returns a position before SPEC-0005.

# Side effects and observability

No log line per ping: 20 to 500 a second would hide everything else.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Online is judged when reading | A job that marks riders offline | A visible status, and an event at that moment | Always wrong between two runs, and one more thing that can stop | Somebody must be told when a rider goes offline |
| Our clock decides who is online | The clock of the phone | Knows when the position was really taken | A wrong clock would make a rider offline for ever, or never | No reason expected |
| 200 with `STORED` or `OUTDATED` | 204 without a body | Fewer bytes | Nobody could see that a ping was ignored | Mobile data matters more than finding errors |
| 200 for an outdated ping | 409 | Shows it as a problem | It is normal after a tunnel, and a phone would send it again | No reason expected |
| 403 for a foreign ID | 404, as for orders | One rule | An order ID is a secret worth keeping; here the answer is the same for every foreign ID, and 403 names the mistake | No reason expected |
| One statement per ping | Collect pings and write them in batches | Fewer commits | Positions would be older, and a batch lives only in memory. 20 a second is little | Several thousand pings a second |
| `recorded_at` is read as text and must have an offset | Let the JSON library turn it into a time | No code of ours | It also takes a bare number and guesses whether it means seconds or milliseconds, and it answers without naming the field | Phones can only send numbers. Then with a field that names the unit |
| Write during the request | A queue in front | Absorbs peaks | One more part, older positions, no need at this rate | The same |
| Only the latest position | Keep the history | Routes, disputes, better arrival times | The brief does not ask for it, and the table would grow by millions of rows a day | A feature needs it. Then in a separate table |

Why this table and not Redis or PostGIS: ADR-0006 and ADR-0014.

# Acceptance tests

Over HTTP on PostgreSQL 19, unless marked *SQL*.

1. **Ping:** flat, and inside `location`: 200 `STORED`, stored exactly; a second ping replaces the first, still one row.
2. **Validation:** missing half, 90.1 and 180.1, text, `null`, unreadable time, broken JSON: 400 and nothing stored. The limits themselves are accepted. Unknown fields are ignored.
3. **Access:** no token 401; customer, restaurant and admin 403; another rider's ID and an unknown ID give the same 403.
4. **Order of pings:** an older `recorded_at` gives `OUTDATED` and changes nothing; a ping without a time is stored; an older one is stored when the last ping is 61 seconds old.
5. **Online** (*SQL*, times set in the past): 59 seconds is found, 61 seconds is not, a rider without a row is not.
6. **Search:** nearest first out of several; one in a corner of the square but outside the circle is not found; distances agree with values calculated outside the application.
7. **Never waits for dispatch, forced:** the capacity row is locked by another transaction and a ping still succeeds.
8. **Parallel first pings of one rider, forced:** both succeed, one row.
9. **Test riders:** online directly after the hook, within 2 km of `near`; a failure in the hook leaves no position behind.
10. **Load,** documented as a benchmark: 100 riders with 20 pings a second and 2,500 riders with 500 a second through the real endpoint. Expected: no errors, 95 of 100 pings under 50 ms. Result: BENCH-0003.

# Open questions

None.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-24: body, clock and first ping of test riders answered by the owner.
- 2026-12-24: full contract, rejected alternatives and test plan proposed. Not approved yet.
- 2026-12-24: contract and test plan approved by the owner, with k6 as the tool for the load test.
- 2026-12-24: implemented, tests 1 to 9. The load test follows as a benchmark. The refusal of a time without offset or as a number is written down as a rejected alternative.
- 2026-12-24: test 10 done, both loads are within the target (BENCH-0003).
- 2026-12-24: the search returns and locks one free rider, as announced, because that is all dispatch needs.
