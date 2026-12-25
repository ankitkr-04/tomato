---
id: SPEC-0010
title: Two orders on one route, when riders are scarce
type: spec
status: approved
visibility: public
summary: When more orders wait than riders are free around a restaurant, a second order goes to a rider who is already collecting there, if nobody gets the food much later.
code: [src/main/java/com/indiaai/tomato/dispatch, src/main/java/com/indiaai/tomato/tracking/RouteRule.java, src/main/java/com/indiaai/tomato/tracking/ArrivalRule.java, src/main/java/com/indiaai/tomato/orders/OrderAssignments.java, src/main/java/com/indiaai/tomato/orders/OrderTracking.java, src/main/java/com/indiaai/tomato/riders/RiderPlaces.java, src/main/resources/db/migration/V6__pairs.sql, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/dispatch/PairTests.java, src/test/java/com/indiaai/tomato/dispatch/PairRaceTests.java, src/test/java/com/indiaai/tomato/dispatch/SurgeTests.java, src/test/java/com/indiaai/tomato/tracking/RouteRuleTests.java]
related: [SPEC-0004, SPEC-0005, SPEC-0007, DOM-0001, DOM-0002, DOM-0003, ADR-0005, TEST-0003, BENCH-0008]
supersedes: []
superseded_by: []
---

# Goal and scope

Two bonus features of the brief, "batching 2 orders on one route to one rider" and "surge-aware assignment", are one rule here: the surge decides **when**, the route decides **who**.

Today a rider can already carry two orders, but only by chance: the nearest rider with a free place gets the order, also when the first customer lives in the opposite direction.

In scope: the choice of the rider during a surge, the arrival time of a rider's second customer, and an endpoint that shows the state.

Out of scope: orders from two restaurants, three or more orders on one route, prices, starting before READY, waiting on purpose for a second order.

# Contract

## Surge

Around a restaurant, within the radius that dispatch uses for the order (SPEC-0004):

- **waiting orders:** READY, without a rider and without an open offer, the present one included;
- **free riders:** online and with no order and no open offer at all.

It is a surge when `waiting orders > free riders × surge-above`. With the default 1.0: more orders wait than riders have nothing to do.

## Who gets the offer

| Situation | Offer goes to |
|---|---|
| No surge | The nearest rider with a free place, exactly as in SPEC-0004 |
| Surge, and a rider fits | The rider whose second customer loses least time |
| Surge, and nobody fits | The nearest rider with a free place, as in SPEC-0004 |

A rider **fits** when all of this is true:

1. online, with a free place,
2. has exactly one order: accepted, from the **same restaurant**, still READY, so not picked up,
3. was not asked for this order before,
4. the second customer gets the food at most `max-delay` later than by a direct ride.

**The route.** The nearer customer is always first. Comparing both sequences leads to the same answer: the way between the two customers is part of both, so only the first leg differs. The delay of the farther customer is

`ride(restaurant, near) + stop + ride(near, far) − ride(restaurant, far)`

with the assumptions of SPEC-0005 (straight line × 1.4, 20 km/h) and 2 minutes for a stop.

| Two customers | Delay of the second | Pair? |
|---|---|---|
| Same road, at 2 and 3 km | 2 min | Yes |
| Next door, at 3 km | 2 min | Yes |
| Both at 2 km, 60 degrees apart | 10.4 min | No |
| Opposite sides, at 1 km each | 10.4 min | No |

**It stays two offers.** Each order has its own offer with its own 30 seconds, because the brief gives an offer one `order_id`. The rider can take one and let the other pass.

## Arrival time (changes SPEC-0005)

Until now the time ignores a second order of the same rider. New: the ways and stops before a customer count.

1. What is on the bike is delivered first, the nearest customer next.
2. Then the rider goes to the restaurant of the oldest order that is not picked up, takes all READY orders of that restaurant, and continues with 1.
3. Each customer served before adds one stop.

Only accepted orders count. A rider with one order has exactly the arrival time of before. Tracking and support (SPEC-0007) share the rule, so both name the same time.

The rider decides the real sequence. When it differs, the time corrects itself with the next ping or status.

## State for an admin

`GET /api/dispatch/surge`, only for an admin, read-only:

```json
{"pairing_enabled": true,
 "waiting_orders": 12,
 "free_riders": 5,
 "restaurants": [{"restaurant_id": "…", "waiting_orders": 7, "free_riders": 3, "surge": true}],
 "pairs_last_hour": {"offered": 21, "accepted": 19}}
```

`restaurants` holds those with waiting orders, most waiting first, at most 50. Refusals: 401, 403, 429, 503 as everywhere.

## Settings

| Setting | Default | Meaning |
|---|---|---|
| `tomato.dispatch.pairing.enabled` | `true` | `false`: SPEC-0004 without any change |
| `tomato.dispatch.pairing.max-delay` | `6m` | Longest delay of the second customer, one stop included |
| `tomato.dispatch.pairing.surge-above` | `1.0` | Waiting orders for each free rider. 0 means always |
| `tomato.tracking.stop-time` | `2m` | Handing over at a door. For the route and the arrival time |

All are variables in `.env` too, such as `TOMATO_DISPATCH_PAIRING_MAXDELAY=4m`. The application does not start when `max-delay` or `stop-time` is negative or `surge-above` is negative.

**Why these numbers.** 6 minutes: research on food delivery names 6 to 8 minutes as the longest acceptable delay. After the stop of 2 minutes, 4 minutes remain, about 1.3 km of road. A stop: 90 to 120 seconds are usual. Both are assumptions, not measured by us.

# Preconditions and validation

None beyond SPEC-0004.

# Postconditions and state transitions

Those of SPEC-0004. New: an offer that was made because of the route names the first order (`offers.paired_with`), so that every pair can be checked later.

# Invariants

DOM-0003, all rules unchanged. **This feature changes only who is asked, never what is allowed:** one live offer for each order, load never above capacity, 30 seconds for each offer.

# Failure and retry behaviour

| Situation | Result |
|---|---|
| The fitting rider is locked by another worker | The next fitting one, then the nearest rider |
| The first order is picked up or cancelled while the second is being offered | The offer stands. The rider may accept or let it pass, as with any order today |
| The offer is not accepted | The next step looks again, without this rider |
| The first order is cancelled after both were accepted | The second stays; its arrival time gets shorter |

# Transactions and concurrency

The step of a worker in SPEC-0004 gets one addition before point 4:

1. Read the riders who are collecting at this restaurant, with their customers. Mostly there are none, and nothing else is read.
2. Calculate the delays in Java and sort the fitting riders. Nobody fits: go on as before.
3. Read waiting orders and free riders. No surge: go on as before.
4. In **one** statement lock the best of them that is not locked (`FOR NO KEY UPDATE OF riders SKIP LOCKED LIMIT 1`), and check again that the load is 1 and below capacity. Then add 1 and insert the offer.

The lock order stays job, order, offer, rider. The first order is only read, never locked, because a transaction locks one order.

If step 4 finds nobody, the nearest rider is searched as before. A rider who was locked by somebody else is then not held (tested). One case is different, checked on PostgreSQL 19.0: a rider who changes in the milliseconds **while** the statement runs, and no longer fits, stays locked until this transaction ends. Two riders are then locked for a moment. That cannot become a deadlock, because after this point the worker never waits for a rider: the next search passes over locked ones too.

Storing `paired_with` checks that the first order exists. That check does not wait for somebody who is changing the order, because all changes use `FOR NO KEY UPDATE` (tested). Otherwise a worker could hold a rider and wait for an order, against the lock order.

Migration V6: column `offers.paired_with`, and one partial index on `orders` with the few that are on the way. Measured with 100,000 orders, 1,700 of them on the way: the riders who are collecting at a restaurant are found in 0.4 ms, without the index in 8.7 ms. A second index by restaurant would need 0.1 ms, which nobody would notice, and would have to be kept up to date with every order.

# Authorization and visibility

The rider sees both orders, as today. A customer does not learn about the other one, but sees the rider take another way, and the arrival time explains it.

# Side effects and observability

The endpoint above, and a DEBUG line for each pair with the delay.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Pair only in a surge | Always pair when the route fits | Fewer kilometres | With free riders each customer is served sooner alone, and the brief wants the nearest rider | Riders are paid by the kilometre |
| Limit the delay of the second customer | "Destinations less than 1.5 km apart" | One comparison | Two customers on opposite sides of the restaurant are near each other and still a bad pair | No reason expected |
| Two offers | One offer for both | One decision for the rider | The brief fixes `{"offer_id", "order_id"}` | A rider app of our own |
| Add to a rider who has accepted | Look for two waiting orders and offer both at once | Pairs also for riders without an order | A transaction would lock two orders and two places. The second waiting order finds the rider anyway, as soon as the first is accepted | The load test shows few pairs |
| Same restaurant | Restaurants up to 500 m apart | More pairs | A second stop with unknown waiting time; the first food gets cold | Restaurants close together, such as a food court |
| Surge switches pairing on | A wider radius in a surge | More riders in reach | Sends scarce riders on longer empty ways. The radius grows with the waiting time already | Riders are far away, not busy |
| Surge switches pairing on | Higher prices | Brings more riders | There are no prices for delivery and no pay in the brief | Never here |
| Surge around the restaurant | One number for the whole city | Simpler | A full centre and an empty suburb average out | No reason expected |
| Count riders with nothing to do | Count free places | Larger number | A rider on the way to a far customer has a free place, but is no help now | No reason expected |
| The next stop is the nearest customer | Store a planned route | The time never changes its sequence | No endpoint tells the rider a sequence, so the plan would often be wrong | A rider app that shows the route |
| Own admin endpoint | Only a log line | Nothing to build | A bonus feature that nobody can see working | No reason expected |

# Acceptance tests

On PostgreSQL 19 unless marked *unit*. All existing tests must pass **unchanged** with pairing switched on.

**The rule**

1. *Unit:* each row of the route table; exactly `max-delay` fits, one second more does not; both customers exchanged give the same answer.
2. *Unit:* values that make no sense stop the start.

**Who is asked**

3. No surge: the nearest rider gets the offer, although another one is collecting at the same restaurant.
4. Surge: the collecting rider gets it, although a rider without an order is nearer. The stored offer names the first order, and the answer to the rider keeps exactly the two fields of the brief.
5. Exactly as many waiting orders as free riders is no surge; one more is.
6. Not chosen: picked up already, other restaurant, no free place, offline, asked before, two orders already, route too long. Each time the nearest rider is asked instead.
7. Of two fitting riders, the one with the smaller delay.
8. Switched off: test 4 gives the nearest rider.
9. The second offer expires: the first order stays with its rider, one place is free again, the next step asks another rider.

**Races, forced**

10. Two workers, two waiting orders, one fitting rider with one place: one offer each at most, load 2, the other order goes elsewhere or waits.
11. The fitting rider is locked by another connection: the worker does not wait and holds no lock on that rider afterwards.
12. The first order is picked up, and in a second run cancelled, between reading and locking: no rule of DOM-0003 is broken and the load is right.
13. Four workers and many orders of one restaurant: no deadlock, every place filled once.
14. A failure after the offer was inserted leaves no offer and no load.

**Arrival time**

15. *Unit:* calculated by hand: both collected, one collected, none collected, two restaurants, three orders; one order gives the old value.
16. Over HTTP: the second customer's time holds the first stop, and drops when the first order is delivered. Support names the same time.

**Endpoint**

17. Numbers of a prepared situation, counted by hand; 401 and 403 for all others.

**Load**

18. The load test of BENCH-0004 with pairing on: the same audit, no rule broken, READY to first offer not noticeably slower.
19. The simulator, with riders who collect two orders at once: the same seed with pairing off and on. Reported: kilometres, READY to delivered (median, 95 of 100, longest), number of pairs. **If pairing does not make things better, it is switched off by default and the document says so.** Result (BENCH-0008): 4 of 100 kilometres less, no noticeable gain in time, no harm. The owner decided to leave it on.
20. Planted mistakes in the new code, as for dispatch.

# Open questions

None.

# History

- 2026-12-25: proposed. The owner wants the limit as a setting, the admin endpoint, and the first stop in the arrival time of the second customer.
- 2026-12-25: rules, settings, admin endpoint, change of the arrival time and test plan approved by the owner.
- 2026-12-25: implemented. Two details of the plan were wrong and are corrected under "Transactions and concurrency": one index is enough, and a search that finds nobody can keep one rider locked for a moment.
- 2026-12-25: measured (BENCH-0008). The gain is small. The owner decided that pairs stay on by default, because they do no harm.
