# How dispatch works

A restaurant says "ready". Within seconds the nearest free rider must be asked, and never two riders for one order, however many things happen at once. This page tells how. The contract is [SPEC-0004](specs/SPEC-0004-dispatch.md), the rules are [DOM-0003](domain/DOM-0003-core-invariants.md).

## The way of one order

```mermaid
sequenceDiagram
    participant R as Restaurant
    participant A as Application
    participant D as PostgreSQL
    participant W as Worker
    participant B as Rider
    R->>A: READY
    A->>D: one transaction: status and job
    A-->>R: 200, the request is over
    W->>D: take a due job (looks 5 times a second)
    W->>D: lock the order, then the nearest free rider
    W->>D: take a place, save the offer, job sleeps 30 s
    B->>A: which offers do I have?
    B->>A: accept
    A->>D: lock order and offer, then look at the clock
    A-->>B: 200, or 409 when it is too late
```

If nobody accepts within 30 seconds, the job wakes up, the worker gives the place back, and the next step asks the next rider. If no rider is free, the job sleeps for 1, 2, 4, 8 and then always 10 seconds. An order never fails because riders are missing.

## Which rider

The nearest one who

1. sent a position within the last 60 seconds,
2. has a free place,
3. is within 5 km of the restaurant, or 10 km once the order has waited for 30 seconds,
4. was not asked for this order before. When nobody else is left, they are asked again after 30 seconds.

The distance is exact (haversine), after a fast square has removed everybody who is far away ([ADR-0014](adr/ADR-0014-nearest-rider-square-then-distance.md)). When more orders wait than riders are free, a rider who is already collecting at the same restaurant can get a second order on the same route ([SPEC-0010](specs/SPEC-0010-pairs-and-surge.md)).

## Three ideas that make it safe

**1. The queue is a table.** Status and job are saved in one transaction, so there is no order without a job, also after a crash. `FOR UPDATE SKIP LOCKED` gives each worker another row, and nobody waits.

**2. Choosing, checking and locking a rider is one statement:**

```sql
SELECT ... FROM rider_locations JOIN riders ...
WHERE metres <= :radius AND load < capacity ...
ORDER BY metres LIMIT 1
FOR NO KEY UPDATE OF riders SKIP LOCKED
```

Between "this rider is free" and "I have this rider" there is no moment in which somebody else could come. The place is taken with the **offer**, not with the accept, so two open offers never compete for the last place.

**3. The database refuses the impossible.** A unique index allows one live offer for each order. A check keeps the load of a rider between 0 and the capacity. Even wrong Java code could not break these two.

Everybody takes locks in the same order: job, order, offer, rider, and never two riders in one transaction. So nobody waits in a circle.

## The worst moments

Each one has a test that forces it to happen ([how](TESTING.md#how-a-race-is-forced)). All are in `DispatchRaceTests`.

| What happens at the same moment | What comes out | Why | Test |
|---|---|---|---|
| Two workers want the same order | One offer | The second one skips the locked job | `twoWorkersMakeOneOfferForOneOrder` |
| Two orders want the last place of a rider | One gets it, the other waits | The second one skips the locked rider, and later sees no free place | `twoOrdersCannotTakeTheLastPlaceOfARider` |
| Accept just before the end, while the worker wants to end the offer | The accept wins | It has locked the order first | `anAcceptJustBeforeTheEndBeatsTheExpiry` |
| Accept while the worker is ending the offer | 409 | The offer has ended | `anAcceptDuringTheExpiryIsTooLate` |
| An accept that came in time has to wait for a lock until the time is over | 409 | The clock is read **after** the locks | `anAcceptThatWaitedUntilTheEndIsTooLate` |
| Accept during a cancellation | 409, the place is free again | Both lock the order first | `acceptingDuringACancellationIsRefused` |
| The rider presses "accept" twice | Twice 200, one place taken | The second one finds its own accept | `theSameAcceptTwiceAtOnceSucceedsTwiceAndTakesOnePlace` |
| A step fails in the middle | Nothing is left behind, the job waits 5 seconds | One transaction | `aFailureHalfwayLeavesNoOfferAndNoTakenPlace` |

**The trap that we found:** with a single `UPDATE ... WHERE expires_at > now`, a late accept could win. If PostgreSQL has to wait for a lock and the other side changes nothing, it does not look at the condition again. So locking and checking are two statements.

## Measured

| | |
|---|---|
| 300 orders in 2 minutes with 100 riders, on a laptop | No rule broken. First offer after 0.11 s, 95 of 100 within 0.20 s ([BENCH-0004](benchmarks/BENCH-0004-dispatch-under-load.md)) |
| The same load on the public server, with riders who do not answer and every accept sent twice | 300 of 300 delivered, no rule broken ([TEST-0003](testing/TEST-0003-simulator.md)) |

After each load test the database is asked whether any order ever had two riders, or any rider too many orders: [audit.sql](../scripts/benchmarks/audit.sql).

## What it cannot do

- **A rider who disappears after accepting** keeps the order. An admin can only cancel it.
- **A rider cannot say no.** The offer runs to its end, because the brief has no such request.
- **"Nearest" has one exception:** a rider who is locked by another worker at that moment is passed over. It lasts milliseconds, and waiting could lock two workers against each other.
- **Thousands of jobs a second** would need a message broker ([ADR-0004](adr/ADR-0004-dispatch-queue-in-postgresql.md)). The load of the brief is 2.5.
