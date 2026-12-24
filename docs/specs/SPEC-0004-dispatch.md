---
id: SPEC-0004
title: Dispatch and offers (M4)
type: spec
status: approved
visibility: public
summary: Background workers offer each READY order to the nearest free rider, for 30 seconds at a time, with no double assignment and no rider above capacity.
code: [src/main/java/com/indiaai/tomato/dispatch, src/main/java/com/indiaai/tomato/orders/OrderAssignments.java, src/main/java/com/indiaai/tomato/orders/OrderFollowUp.java, src/main/java/com/indiaai/tomato/riders/RiderPlaces.java, src/main/resources/db/migration/V5__dispatch.sql, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/dispatch, src/test/java/com/indiaai/tomato/riders/NearestRiderTests.java, src/test/java/com/indiaai/tomato/AccessMatrixTests.java]
related: [ADR-0011, ADR-0014, ADR-0004, ADR-0005, ADR-0006, DOM-0001, DOM-0002, DOM-0003, SPEC-0001, SPEC-0002, SPEC-0003]
supersedes: []
superseded_by: []
---

# Goal and scope

Within seconds of READY the nearest free rider gets an offer. An offer that is not accepted in 30 seconds goes to the next rider.

In scope: the job queue, the workers, offers, accepting, reserving and releasing places, and what a rider may see of an offered order.

Out of scope: declining an offer, taking an accepted order away from a rider, two orders planned together, surge (see "Later").

# Contract

| Endpoint | Caller | Success |
|---|---|---|
| `GET /api/riders/{id}/offers` | That rider, admin | 200 `{"offers": [{"offer_id", "order_id"}]}`, only open offers, oldest first |
| `POST /api/riders/{id}/offers/{offerId}/accept` | That rider only | 200 `{"result": "ACCEPTED", "offer_id", "order_id"}`, also when the same rider repeats it |

Paths and the list are fixed by the brief. The list therefore has no extra fields. Accept needs no body.

**An admin cannot accept for a rider.** The rider carries the order, so only the rider can agree to it. Otherwise an order could belong to somebody who never said yes.

## Refusals

| Status | `code` | When |
|---|---|---|
| 401 | `UNAUTHENTICATED` | No valid token |
| 403 | `FORBIDDEN` | The ID in the path is not the caller's own (an admin may read), or the role may not use the endpoint |
| 404 | `NOT_FOUND` | No such offer for this rider, also when it belongs to another rider |
| 409 | `OFFER_EXPIRED` | More than 30 seconds have passed |
| 409 | `OFFER_UNAVAILABLE` | The offer ended for another reason, such as a cancelled order |
| 503 | `BUSY` | The order was locked, or no database connection was free, for more than 3 seconds (SPEC-0001, SPEC-0002) |

## Who gets the offer

A rider is **eligible** when all of this is true:

1. online (SPEC-0003),
2. load below capacity,
3. inside the radius around the restaurant,
4. not asked for this order before.

The nearest eligible rider gets the offer. If there is none, rule 4 is relaxed: a rider may be asked again when the earlier offer ended at least 30 seconds ago. If there is still nobody, the order waits and tries again. It never fails for lack of riders.

**Radius:** 5 km at once, 10 km when the order has been READY for 30 seconds, never farther. Inside the radius the nearest rider always wins, so a smaller start would not find a better one; it would only let orders wait. In the evaluation data a rider and a restaurant can be 4 km apart, because both lie within 2 km of the same point.

## Settings

Everything the brief leaves open can be changed in `application.yaml` without touching code:

```yaml
tomato:
  dispatch:
    workers: 2
    poll-every: 200ms
    offer-valid-for: 30s        # fixed by the brief
    ask-again-after: 30s        # the same rider, for the same order
    radius-km: 5
    wide-radius-km: 10
    widen-after: 30s
    retry:                      # while no rider is free
      initial-delay: 1s
      multiplier: 2.0
      max-delay: 10s
    pause-after-error: 5s
```

The wait before try number n (counted from 0) is `initial-delay × multiplier^n`, at most `max-delay`. The count starts again after each offer.

| `multiplier` | Name | Waits with the other values above |
|---|---|---|
| 1.0 | Fixed delay | 1, 1, 1, 1 seconds |
| 1.5 | Exponential backoff | 1, 1.5, 2.3, 3.4 ... 10 seconds |
| 2.0 | Exponential backoff (default) | 1, 2, 4, 8, 10 seconds |

**Why doubling by default:** orders in an area without riders wait for ever and stand in the same line as new ones. With a fixed second, 1,000 of them delayed every new order by 4.4 seconds, with doubling 0.5 (BENCH-0004). The price: the order that has waited longest asks least often. When all riders are full, the last orders get their offer about 3 seconds later.

The application refuses to start with values that make no sense: a multiplier below 1, a `max-delay` below `initial-delay`, a wide radius below the normal one, or a time or radius that is not positive. `workers: 0` switches the workers off; tests use it to run each step themselves.

# Postconditions and state transitions

| Event | Order | Offer | Rider's load | Job |
|---|---|---|---|---|
| Restaurant sets READY | READY | None | Same | Created, due now |
| Worker finds a rider | READY | PENDING, ends in 30 s | +1 | Due when the offer ends |
| Worker finds nobody | READY | None | Same | Due after the retry delay |
| Rider accepts | READY, `rider_id` set | ACCEPTED | Same | Removed when next due |
| Offer ends unanswered | READY | EXPIRED | −1 | Due now |
| Order cancelled | CANCELLED | A live one becomes CANCELLED | −1 if there was a live offer | Removed when next due |
| Delivered, or delivery failed | DELIVERED, DELIVERY_FAILED | Stays ACCEPTED | −1 | Already gone, or removed when next due |

Accepting does not change the status of the order (DOM-0001).

# Invariants

DOM-0003 rules 1, 2, 3, 7, 8 and 9.

# Failure and retry behaviour

| Situation | Result |
|---|---|
| The application stops in the middle of a step | The transaction rolls back; the job is still due and another worker takes it |
| A step fails with an error | Rolled back and logged. The job waits `pause-after-error`, so one broken job cannot block the others. It is never dropped |
| The rider gets no answer to an accept | Repeating it gives 200 |
| All riders are full | Orders wait. A freed place goes to the first waiting order that asks, which is not always the oldest |
| The database crashed and positions are gone | Riders are offline until their next ping; orders wait |
| A rider goes offline with an open offer | The offer runs to its end, then the next rider is asked |
| **A rider disappears after accepting** | **Not solved in version 1.** The order keeps its rider. An admin can cancel it, with a refund (ADR-0013). See "Later" |

# Transactions and concurrency

Each step is one short transaction without any call to another system. Locks are always taken in the order job, order, offer, rider (DOM-0003 rule 7).

**Worker, one step**

1. Take one due job with `FOR UPDATE SKIP LOCKED`, the one that has been due longest.
2. Lock the order. If it is not READY or has a rider, delete the job and end.
3. If it has a PENDING offer whose time is over: mark it EXPIRED, release the place, make the job due now, and end. The next step looks for the next rider. Both in one transaction would hold two riders, which rule 7 forbids.
4. Otherwise pick the nearest eligible rider in one query with `FOR NO KEY UPDATE OF riders SKIP LOCKED LIMIT 1`, add 1 to the load, insert the offer, and make the job due at its end.

**Accept**

1. Read which order the offer belongs to. No lock yet.
2. Lock the order, then the offer.
3. In a separate statement, set ACCEPTED if the offer is PENDING and `expires_at > clock_timestamp()`. DOM-0002 explains why this must be separate.
4. Set the rider on the order. If step 3 changed nothing, the state of the offer decides between 200 and 409.

**Status changes** (SPEC-0002) already lock the order first. READY then also inserts the job. CANCELLED, DELIVERED and DELIVERY_FAILED then lock the live offer and release the place, once, because each order reaches such a status only once.

**Checked on PostgreSQL 19.0 before writing this:** the query in step 4 passes over a rider whom another session has locked, and also one who became full after the query had started. With one place left and 20 sessions, one got it. A ping does not wait for a locked rider.

## Tables (migration V5)

- `riders.load`: starts at 0, check `load BETWEEN 0 AND capacity`. A place released twice is therefore an error and not silently a wrong number.
- `offers`: ID (`uuidv7()`), order, rider, status, created, `expires_at`, accepted, ended. The status DECLINED of DOM-0002 is not allowed yet, because nothing can decline. Unique `order_id` where the status is PENDING or ACCEPTED. Index on the rider for PENDING.
- `dispatch_jobs`: the order as primary key, so an order has one job; ready since, due at, number of tries. Index on due at.
- Orders that are READY already get a job.

# Authorization and visibility

- A rider sees an order while an open offer for it exists, and after accepting it. When the offer ends unanswered, the order answers 404 again.
- **Pickup before accepting:** the offered rider sees the order but is not its rider yet. The answer is 409 `ILLEGAL_TRANSITION`, because the same request works once the rider has accepted. 403 would say "never".

# Side effects and observability

- A warning when a job has been overdue for more than 5 seconds, at most every 10 seconds: the workers cannot keep up. Workers that do not run at all cannot write it.
- Time from READY to the first offer, and offers per order, can be read from the tables with SQL.

# Code structure

- `dispatch` holds the workers, offers and the two endpoints.
- `orders` declares a small interface with one call, "the status has changed". `dispatch` implements it, and the call runs in the transaction of the status change. So `orders` does not depend on `dispatch`.
- `orders` gives `dispatch` a small class with only what it needs: lock an order, set its rider. `OrderPayments` is the model.
- `riders` picks and reserves the rider and releases the place, because it owns positions and load.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Radius 5 km, then 10 km | Start at 100 to 500 m and grow | A rider who becomes free close by a moment later may get the order | Orders wait although a rider is free; "within seconds" is the requirement | Riders are so many that most orders have one within 500 m |
| Radius 5 km, then 10 km | Up to 15 km | Fewer orders without a rider | About an hour on the road (15 km × 1.4 at 20 km/h); the food is cold | Areas with few riders |
| An offer ends after 30 seconds | A decline endpoint | The next rider is asked sooner | The brief has none | Version 2 with a rider app |
| All riders serve all restaurants | Only riders of the same evaluation call | Riders left from an earlier run cannot delay an order | They are offline after 60 seconds anyway; a rule only for tests changes what is tested | Such riders do delay a run |
| Wait doubles up to 10 seconds | Fixed wait of one second, our first choice | A freed place is used at once, 3 seconds sooner in a rush | Orders without a rider nearby add up and delay all new ones by seconds (BENCH-0004). Available through `multiplier: 1` | Such orders are ended after some time |
| Wait doubles up to 10 seconds | New orders always first | No delay for new orders at all | Another rule and index to explain; orders that wait for a full rider could starve | Several thousand orders wait at once |
| Waiting orders take turns | Strictly the oldest first | Fair at first sight | Old orders in an area without riders would hold up all others | The load test shows orders that wait far longer than the rest |
| Ask the same rider again after 30 seconds | Never again | Simplest rule | With few riders an order would be stranded for ever | No reason expected |
| Ask the same rider again after 30 seconds | At once | No pause | A rider who is not looking would hold a place without a break, while other orders need it | No reason expected |
| Skip a locked rider | Wait for that rider | Always the nearest | After waiting, the lock on a full rider stays until the end; taking the next one means two riders locked, and two workers can deadlock (DOM-0003) | No reason expected |
| Two workers | One worker | No competition for riders | The brief asks for safe parallel dispatch, and one stuck step would stop everything | No reason expected |
| Workers look every 200 ms | `LISTEN/NOTIFY` | Starts a few milliseconds after READY | One connection for it alone, signals are lost on a reconnect, so looking regularly is needed anyway | 200 ms are too slow |
| One job per order, also for the expiry | A separate job that ends offers | Each does one thing | Two processes would compete for the same offer | No reason expected |
| Pick and lock in one query | Read candidates first, then lock one of them | Works with positions stored outside PostgreSQL | Candidates are out of date when they are locked, and near riders are often full in a burst | Redis positions are added as an option (ADR-0002) |
| An interface that `orders` calls | Spring application events | No interface | Who reacts, and in which transaction, cannot be seen in the calling code | Many modules need to react |
| One call for every status change | Two calls, "ready" and "ended" | Names exactly what dispatch needs | `orders` would have to know which statuses matter to dispatch | No reason expected |
| 409 for a pickup before accepting | 403 | The rider is not assigned yet | The right rider asks too early. 403 means that repeating never helps, but after accepting the same request works | No reason expected |
| Admin may read offers | Admin may accept for a rider | A way out when a rider's phone fails | The order would belong to somebody who never agreed | An admin can move an order to another rider |

# Acceptance tests

On PostgreSQL 19. The workers are off, and the test starts each step itself, unless marked *workers on*. Time is tested by writing past timestamps, not by waiting. A test fails if a wait it needs is never seen.

1. **Nearest wins:** three riders at different distances; also when the nearest is offline, full or outside the radius.
2. **Radius:** a rider at 7 km gets nothing at first and an offer once the order has been READY for 30 seconds; a rider at 11 km never.
3. **Offers list:** open ones only, exact fields of the brief; another rider gets 403, an admin 200.
4. **Accept:** 200, order has its rider and stays READY; repeated 200; another rider's offer 404; an admin 403.
5. **Too late:** 409 before and after the worker has marked the offer EXPIRED.
6. **Moving on:** after the expiry the next rider is asked and the first one's place is free. With nobody else, the first is asked again after 30 seconds and not before.
7. **Places:** released once on delivery, failed delivery, cancellation and expiry.
8. **Waiting:** no rider, then one comes online and gets the offer.
9. **Settings:** delays for multiplier 1, 1.5 and 2 with the upper limit (*unit*); refused values (*unit*).
10. **Visibility:** the order is visible while offered, 404 after the expiry; pickup before accepting is refused.
11. **Migration:** an order that is READY before V5 gets a job.
12. **Forced races:** two workers, one order; two orders, one free place; accept against expiry in both orders; an accept that waits for the lock until its time is over; accept against cancellation in both orders; the same accept twice in parallel; two workers and the same two riders without a deadlock.
13. **All or nothing:** a failure after the offer is inserted leaves no offer, no load and a job that is still due.
14. **Broken job:** it pauses, and the others go on.
15. **Whole flow** (*workers on*): paid, READY, offer, accept, pickup, delivery over HTTP.
16. **Load test with k6** (*workers on*): 100 riders with 2 places, 300 orders in 2 minutes, some riders never answer. Afterwards SQL checks: no order with two live offers, no load above capacity, `load` equal to PENDING plus accepted and unfinished orders, no accept after its end. Reported: READY to first offer (p50, p95, maximum) and the longest wait.
17. The rider search is measured again with places and exclusions, and pings are measured while dispatch runs.

# Later

Only when all mandatory parts work, and switched off without any effect on them:

- **Two orders for one rider:** same restaurant, not picked up yet, both sequences of delivery compared, the first customer at most 6 minutes later. Two separate offers, because an offer has one order. Preferred only while more orders wait than riders are free.
- **Surge:** waiting orders divided by free riders in an area. It switches the pairing on. No prices.
- **Version 2:** an admin takes an accepted order away from a rider, and it is offered again.

# Open questions

None.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-24: radius, offers list, decline, test riders and the later parts answered by the owner.
- 2026-12-24: full contract, rejected alternatives and test plan proposed. The owner asked for the wait before asking a rider again and for the retry delay as settings, and agreed that an admin cannot accept for a rider.
- 2026-12-24: contract, default values and test plan approved by the owner, with 409 for a pickup before accepting.
- 2026-12-24: implemented, tests 1 to 15. Two details differ from the plan and are corrected above: one call for every status change instead of two, and what the warning about overdue jobs can show. The contract is unchanged.
- 2026-12-24: tests 16 and 17 done (BENCH-0004, BENCH-0001). No rule broken. A thousand orders without a rider delay new ones by more than 4 seconds, so other retry defaults are proposed there.
- 2026-12-24: the owner approved `multiplier: 2.0` as the default. Measured in the second run of BENCH-0004.
