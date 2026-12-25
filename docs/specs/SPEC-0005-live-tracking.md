---
id: SPEC-0005
title: Live tracking and ETA (M5)
type: spec
status: approved
visibility: public
summary: Customers and restaurants follow status, rider position and an updating arrival time over SSE. Once a second three queries read all watched orders, positions and what else the riders carry, and every event holds the whole state.
code: [src/main/java/com/indiaai/tomato/tracking, src/main/java/com/indiaai/tomato/orders/OrderTracking.java, src/main/java/com/indiaai/tomato/riders/LocationStore.java, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/tracking, src/test/java/com/indiaai/tomato/AccessMatrixTests.java]
related: [ADR-0002, ADR-0007, ADR-0011, BENCH-0006, DOM-0001, SPEC-0001, SPEC-0002, SPEC-0003, SPEC-0004, SPEC-0010]
supersedes: []
superseded_by: []
---

# Goal and scope

A customer sees status changes, the rider's movement and the arrival time as they happen.

Out of scope: routes from a map service, a log of missed events, several application instances with a shared connection list, the promised time that decides "late" (SPEC-0007).

# Contract

`GET /api/orders/{id}/track` answers 200 with `text/event-stream` and stays open.

```
event: status
data: {"order_id": "...", "status": "PICKED_UP",
       "rider_location": {"lat": 12.95, "lng": 77.61, "received_at": "2026-12-25T13:00:05Z"},
       "eta": {"seconds": 540, "arrives_at": "2026-12-25T13:09:05Z", "uncertain": false}}
```

| Event | When |
|---|---|
| `status` | First event after connecting, and after every status change |
| `location` | The status is the same, but there is a new ping of the rider, a rider has accepted, `uncertain` has changed, or the arrival time has moved by 30 seconds or more |
| `: keepalive` (a comment) | 15 seconds without an event |

**Every event has the same fields and the whole state.** A client only shows the newest one and never has to put pieces together. `rider_location` is null until a rider has accepted and after the end. `eta` is null while the order is not paid and after the end.

Every status is sent, also when two follow each other within a second. After a final status (DELIVERED, CANCELLED, DELIVERY_FAILED) the server closes the stream. A client should not reconnect then; if it does, it gets the final state once more.

## Refusals

| Status | `code` | When |
|---|---|---|
| 400 | `MALFORMED_REQUEST` | The order ID is not a UUID |
| 401 | `UNAUTHENTICATED` | No valid token |
| 403 | `FORBIDDEN` | A rider |
| 404 | `NOT_FOUND` | No such order for this caller |
| 429 | `TOO_MANY_STREAMS` (new) | This user has 300 open streams |
| 503 | `BUSY` | The server has 2,000 open streams or is shutting down |

## Arrival time

`ride(a, b)` = straight distance × 1.4 ÷ 20 km/h. `kitchen` = what is left of 15 minutes since ACCEPTED, 0 from READY on.

| State | Seconds until arrival |
|---|---|
| ACCEPTED or READY, no rider yet | kitchen + ride(restaurant, customer) |
| READY, a rider has accepted | ride(rider, restaurant) + ride(restaurant, customer) |
| PICKED_UP | ride(rider, customer) |
| The rider has other orders too | The ways and stops before this customer count as well, see SPEC-0010 |

`uncertain` is true when

- the kitchen needs longer than the 15 minutes,
- no rider has accepted a READY order yet,
- the last position is older than 60 seconds. It is still shown with its time; we never invent a movement,
- a rider has accepted but no position is stored, for example after a crash of the database (ADR-0006). `rider_location` is then null, and the time is ride(restaurant, customer).

**Known limit:** no endpoint tells the rider a sequence. If the rider takes another one than we assume, the time corrects itself with the next ping or status.

## Settings (`tomato.tracking`)

All in `application.yaml`: `refresh-every: 1s`, `keepalive-every: 15s`, `max-streams: 2000`, `max-streams-per-user: 300`, `max-duration: 2h`, `road-factor: 1.4`, `speed-kmh: 20`, `preparation: 15m`, `stop-time: 2m`, `resend-arrival-after: 30s`. The four values for the arrival time are assumptions, not measured.

300 for each user, because the test of the brief has 300 orders and may give them all to one customer. A write to a client that does not read fails after 10 seconds. That is `server.tomcat.connection-timeout`, because only the web server can end a blocked write.

# Preconditions and validation

The caller may see the order. Checked once, when the stream opens.

# Postconditions and state transitions

None. Tracking only reads.

# Invariants

- A position is shown only for the rider who has accepted this order, never for one who has only been asked.
- What a stream sends was committed before.
- DOM-0003 rule 8: positions are information, they decide nothing.

# Failure and retry behaviour

| Situation | Result |
|---|---|
| Connection breaks, client reconnects | The first event is the present state. Nothing needs to be replayed |
| Client reads too slowly | Only its own sending waits. When it is free again it gets the statuses it missed and the newest position. If one write takes longer than 10 seconds, the stream is closed |
| Client disappears | Noticed at the next event or keepalive, at most 15 seconds later |
| Database does not answer | Streams stay open, keepalives continue, the next refresh tries again |
| Application stops | Streams are closed first, so that the stop does not wait for them. Clients reconnect after 1 to 3 seconds, a random time given by the server |
| Token ends, or 2 hours have passed | The stream is closed; the client reconnects with a valid token |

# Transactions and concurrency

- **One thread** refreshes. Once a second it reads all watched orders in one query (status, event log, rider) the positions of their riders in a second one, and the other orders of these riders in a third one. Without open streams it reads nothing.
- Each stream remembers the number of the last status event it has sent and the last state. Everything newer is sent. So no event can be lost between connecting and listening, and no queue can grow: an order goes through at most five statuses, and of positions only the newest counts.
- **One virtual thread per send,** at most one at a time for each stream. A blocked client blocks only itself. Tomcat threads are not held by open streams.
- No database connection is held while sending.

# Authorization and visibility

The normal `Authorization` header, never a token in the address. The order's customer, its restaurant and admins. Riders are refused: they know where they are, and a rider whose offer has ended would have to be cut off.

# Side effects and observability

Opening and closing at DEBUG. A failed refresh at WARN, once until it works again.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Read the present state once a second | Push each change from the code that makes it, after its commit | Arrives at once instead of after 0.5 s on average | Every place that changes an order or a position must remember to publish; events can overtake each other or fall between snapshot and subscription; a second instance hears nothing | A second is too slow for somebody |
| One query for all streams | One query for each stream | Simpler code | 300 streams would be 300 queries a second | No reason expected |
| Positions through the location store, in a second query | One query that joins them | One round trip less, one snapshot | Positions stay behind one interface, so the store can change without touching tracking. They are information only, so a snapshot some milliseconds later does no harm | Positions stay in PostgreSQL for good and the second query is measurable |
| Restaurants see the rider too | Only the customer sees the rider | Less data for others | The restaurant hands the food over and wants to know when the rider arrives | Riders object |
| Always answer with a stream | 406 when the client accepts only JSON | Stricter HTTP | The path has one format, and a client that forgets the header still gets its events | A second format exists |
| Reading | `LISTEN` and `NOTIFY` of PostgreSQL | At once, also with several instances | A signal is lost while its connection is broken, so reading is needed anyway; every ping would send one | Several instances, or many streams with rare changes |
| Whole state in every event | Only what changed | Fewer bytes | Clients must merge, and a missed event leaves them wrong. An event has about 300 bytes | Thousands of streams on mobile data |
| Virtual thread per send | `spring.threads.virtual.enabled` for the whole application | One line | Removes the limit of 200 requests in front of 10 database connections. An open stream holds no thread anyway | No reason expected |
| Plain arrival time | Smoothed value | The number jumps less | It would be older than the position beside it | Real GPS data that jumps |

# Acceptance tests

Over HTTP on PostgreSQL 19 unless marked. Tests start each refresh themselves, so no test waits for a timer.

1. **First event:** the whole state for each status, exact fields.
2. **Status changes** arrive in order; two between two refreshes both arrive; the stream ends after each final status; a finished order gives one event.
3. **Position:** a ping of the rider arrives; a ping of another rider and of one who has only been asked does not.
4. **Arrival time** (*unit*): each row of the table, calculated by hand; it falls while the rider comes closer.
5. **Old position:** 61 seconds without a ping makes it uncertain; the next ping ends that.
6. **Nothing lost at the start, forced:** the status changes between the check of the caller and the first refresh.
7. **Slow client, forced:** one client stops reading; the others get their events in time; the slow one is closed.
8. **Client gone:** the stream is removed at the next write.
9. **Limits:** one stream more than allowed gets 429, for the whole server 503; a closed one makes room. Both limits come from the settings.
10. **Access matrix** of SPEC-0001, with another customer, another restaurant and a rider. A refusal has the normal error format, also for a client that accepts only `text/event-stream`.
11. **Database failure:** the stream survives and continues.
12. **Shutdown** with open streams ends within a few seconds.
13. **Load with k6 or a small client:** 300 streams and 100 moving riders for a minute. Reported: delay from ping to event, memory for each stream.

14. **When `location` is sent** (*unit*): new ping, rider accepted, `uncertain` changed, arrival time moved by 30 seconds. Nothing for less.
15. **No position stored** and **kitchen late** (*unit*): the arrival time is uncertain.

# Open questions

None.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-24: login, slow clients and ETA values answered by the owner.
- 2026-12-24: full contract, rejected alternatives and test plan proposed. Not approved yet.
- 2026-12-24: approved by the owner with these additions: restaurants see the rider (SPEC-0001 changed to match), 300 streams for each user instead of 20, when a `location` is sent, 10 seconds for a write, missing position, late kitchen, 400 for a malformed ID. Positions are read by a query of their own, so that ADR-0002 stays possible.
- 2026-12-25: the arrival time counts the other orders of the rider (SPEC-0010, approved by the owner).
