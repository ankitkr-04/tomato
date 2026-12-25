# Architecture

A backend that takes food orders, finds the nearest free rider within seconds, and shows the customer where the rider is. The hard part is what must never happen, however many things happen at once: an order with two riders, or a rider with more orders than they can carry.

The answer in one sentence: **one application and one database, and every rule that matters is decided inside a short database transaction.**

- Every decision with the options that were rejected: [decision records](docs/README.md#decisions)
- Every endpoint, and one order from start to end with commands to copy: [Using the API](docs/API.md)
- What we read before deciding, and where our own tests disagreed: [Research](docs/RESEARCH.md)
- The hardest part as one story: [How dispatch works](docs/DISPATCH.md). Also [Security](docs/SECURITY_DESIGN.md) and [How we test](docs/TESTING.md)
- What each endpoint does exactly: [specifications](docs/README.md#specifications), and the API page at `/docs`
- How to run it: [README](README.md). Running: <https://tomato.ankitkr.dev/docs>

## The size of the problem

| | Calculated | Tried on a laptop |
|---|---|---|
| Orders | 50,000 a day are 0.6 a second. If a fifth of them come in one hour, 2.8 a second | 5 and 10 a second for 2 minutes, no rule broken ([BENCH-0009](docs/benchmarks/BENCH-0009-memory-of-the-whole-system.md)) |
| Positions | One every 5 seconds: 100 riders send 20 a second, 5,000 riders 1,000 | 1,000 a second, 95 of 100 under 3 ms. From 1,500 on it gets slower ([BENCH-0003](docs/benchmarks/BENCH-0003-rider-pings-over-http.md)) |
| Live views | One for each customer who is waiting | 2,000 at once ([BENCH-0006](docs/benchmarks/BENCH-0006-live-tracking.md)) |

So the amount is small. **The difficulty is what happens at the same moment,** and that is where the effort went.

## The parts

```mermaid
flowchart LR
    customer[Customer] & restaurant[Restaurant] & rider[Rider] & provider[Payment provider]
    subgraph app [One Spring Boot application]
        orders[orders]
        payments[payments]
        riders[riders]
        dispatch[dispatch<br/>2 background workers]
        tracking[tracking<br/>1 reader each second]
        support[support]
    end
    db[(PostgreSQL 19)]
    ai[AI provider]
    customer -- order, question --> orders & support
    provider -- signed webhook --> payments
    restaurant -- READY --> orders
    rider -- position every 5 s --> riders
    rider -- accept --> dispatch
    tracking -- server-sent events --> customer
    orders & payments & riders & dispatch & tracking & support --> db
    support -- facts to word --> ai
```

| Package | Task | Rules |
|---|---|---|
| `auth` | Login, signed tokens, four roles. One list says who may call what | [SPEC-0001](docs/specs/SPEC-0001-auth-and-roles.md) |
| `orders` | Create an order once, move it only along legal statuses | [SPEC-0002](docs/specs/SPEC-0002-orders.md), [DOM-0001](docs/domain/DOM-0001-order-state-machine.md) |
| `payments` | Check the signed webhook, apply each payment once | [SPEC-0006](docs/specs/SPEC-0006-payment-webhook.md) |
| `riders` | Latest position of each rider, who is online, who is nearest | [SPEC-0003](docs/specs/SPEC-0003-rider-locations.md) |
| `dispatch` | Offer READY orders to riders, one rider at a time, 30 seconds each | [SPEC-0004](docs/specs/SPEC-0004-dispatch.md), [SPEC-0010](docs/specs/SPEC-0010-pairs-and-surge.md) |
| `tracking` | Live status, position and arrival time | [SPEC-0005](docs/specs/SPEC-0005-live-tracking.md) |
| `support` | "Where is my order?" and "why is it late?" from real data | [SPEC-0007](docs/specs/SPEC-0007-ai-support.md) |
| `limits` | Requests for each user | [SPEC-0009](docs/specs/SPEC-0009-rate-limits.md) |
| `evaluation` | The test hook that creates users, off unless switched on | [SPEC-0008](docs/specs/SPEC-0008-evaluation-hooks.md) |

Java 27, Spring Boot 4.2, plain SQL through `JdbcClient`. No ORM, so every lock and every transaction can be seen in the code ([ADR-0003](docs/adr/ADR-0003-plain-sql-explicit-transactions.md)).

## The data

```mermaid
erDiagram
    accounts ||--o| customers : is
    accounts ||--o| restaurants : is
    accounts ||--o| riders : is
    customers ||--o{ orders : places
    restaurants ||--o{ orders : prepares
    riders |o--o{ orders : carries
    riders ||--o| rider_locations : "is at"
    orders ||--|{ order_events : "every change"
    orders ||--o{ payment_events : "is paid by"
    orders ||--o| dispatch_jobs : "waits in"
    orders ||--o{ offers : "is offered in"
    riders ||--o{ offers : gets
```

| Table | What to know |
|---|---|
| `accounts` | Name, role and password hash of everybody. `customers`, `restaurants` and `riders` add their position or capacity; `riders.load` counts the places that are taken, and a check keeps it between 0 and the capacity |
| `orders` | The present status, the amount, and the unique pair of customer and `Idempotency-Key` |
| `order_events` | One row for each change of status: from, to, by whom, when. Rows are only added |
| `order_transitions` | The legal steps. A trigger on `orders` refuses all others |
| `payment_events` | The ID of the event is the primary key, so a repeat finds its first copy. A unique index allows one counting payment for each order |
| `dispatch_jobs` | The queue: one row for each order that needs a rider, with the time of the next try |
| `offers` | Which rider was asked, until when, and how it ended. A unique index allows one live offer for each order |
| `rider_locations` | One row for each rider, overwritten by every ping |

**Rules that the database keeps itself,** so that not even wrong code gets past them:

| This must not happen | What refuses it |
|---|---|
| Two riders are asked for, or have, the same order | Unique index `one_live_offer_per_order` over the offers that are open or accepted |
| A rider has more orders than places | Check `load_within_capacity` |
| An order takes an illegal step | Trigger `legal_order_status` with the table `order_transitions` |
| One request makes two orders | Unique pair of customer and `Idempotency-Key` |
| A payment counts twice | The ID of the event is the primary key, and the unique index `one_payment_per_order` |

The exact columns: [database migrations](src/main/resources/db/migration).

## The life of an order

```mermaid
stateDiagram-v2
    [*] --> PLACED: customer orders
    PLACED --> ACCEPTED: payment succeeded
    ACCEPTED --> READY: restaurant
    READY --> PICKED_UP: rider who accepted
    PICKED_UP --> DELIVERED: rider
    PICKED_UP --> DELIVERY_FAILED: rider
    PLACED --> CANCELLED: customer, restaurant, or 1 hour unpaid
    ACCEPTED --> CANCELLED: customer, restaurant
    READY --> CANCELLED: admin
```

1. **Order.** The `Idempotency-Key` is a unique column of the order itself. Two equal requests at the same moment make one order.
2. **Payment.** The signature is checked over the raw body. Event, payment and new status are saved in one transaction, and a unique event ID makes a repeat harmless. An order that nobody pays is cancelled after an hour, so that a late payment becomes a refund and not a meal ([ADR-0016](docs/adr/ADR-0016-unpaid-orders-end.md)).
3. **READY** saves the status and a job for dispatch in one transaction. The request ends here: no rider is searched inside it.
4. **Dispatch.** A worker takes the job, locks the nearest free rider, takes a place of that rider and saves the offer, all in one transaction.
5. **Accept** within 30 seconds, or the place is given back and the next rider is asked.
6. **Live view.** The customer sees each status, the position and a new arrival time until the delivery.

Steps 3 to 5 in detail:

```mermaid
sequenceDiagram
    participant K as Restaurant
    participant A as Application
    participant P as PostgreSQL
    participant W as Worker
    participant R as Rider
    K->>A: READY
    A->>P: status and job, one transaction
    A-->>K: 200, nobody was searched yet
    W->>P: take the job, lock the nearest free rider, take a place, save the offer
    Note over W,P: one transaction
    R->>A: which offers do I have?
    A-->>R: this one
    alt accepts within 30 seconds
        R->>A: accept
        A->>P: lock order and offer, then read the clock
        A-->>R: 200, the order is yours
    else no answer
        W->>P: close the offer, give the place back
        W->>P: next step: ask the next rider
        R->>A: accept, too late
        A-->>R: 409 OFFER_EXPIRED
    end
```

The legal steps stand in Java **and** in the database, where a trigger refuses all others. A test compares the two.

## Why no order gets two riders

Three layers, each enough for its case, and tests that force the worst moment for each:

1. **Workers never take the same order.** The queue is a table. `FOR UPDATE SKIP LOCKED` gives each worker another row and lets nobody wait.
2. **Choosing and locking a rider is one statement.** Nobody can take the last place in between. The place is taken when the offer is made, not when it is accepted, so two open offers never compete for one place.
3. **The database refuses what must not be.** A unique index allows one live offer for each order, and a check keeps the load of a rider between 0 and the capacity. Wrong Java code could not break these two rules.

Locks are always taken in the same order: job, order, offer, rider. So two transactions never wait for each other in a circle. Every worst moment with its result and its test: [How dispatch works](docs/DISPATCH.md#the-worst-moments). The ten rules with the place that enforces each: [DOM-0003](docs/domain/DOM-0003-core-invariants.md).

If the application stops in the middle of a step, the transaction has either happened or not. The job is still in the table and the next worker takes it. No timer in memory can be lost.

## Decisions that a reader will ask about

| Choice | Instead of | Why | Price |
|---|---|---|---|
| PostgreSQL as the only store ([ADR-0002](docs/adr/ADR-0002-postgresql-single-source-of-truth.md)) | Redis beside it | An order and its job are saved together or not at all. With two stores one of them can be missing after a crash. A store for positions beside it, Redis or the memory of the application, would not know who has a free place | Positions cost writes on a disk database. Measured: 500 pings a second, 95 of 100 under 6 ms |
| A table as queue ([ADR-0004](docs/adr/ADR-0004-dispatch-queue-in-postgresql.md)) | RabbitMQ, Kafka, Redis queue | The same reason: one transaction. 300 orders in 2 minutes are 2.5 a second | Two workers look 5 times a second each, also when there is nothing to do. Thousands of jobs a second would need a broker |
| Square, then exact distance ([ADR-0014](docs/adr/ADR-0014-nearest-rider-square-then-distance.md)) | PostGIS, Redis GEO, hexagons | One query finds the nearest **free** rider and locks them. A geo index beside it would know the distance, but not who is free. Counting hexagon steps picked the wrong rider in 83.5 % of searches | PostGIS searches 4 to 10 times faster. At this size speed does not decide ([BENCH-0001](docs/benchmarks/BENCH-0001-nearest-rider-search.md)) |
| Positions in an unlogged table ([ADR-0006](docs/adr/ADR-0006-rider-locations-unlogged-table.md)) | A normal table | A position is worthless after a minute, so it does not have to survive a crash. PostgreSQL then skips its log for every ping | Gone after a crash of the database. Riders send a new one after 5 seconds |
| Server-sent events ([ADR-0007](docs/adr/ADR-0007-sse-live-tracking.md)) | WebSocket | Only the server has something to say. It is plain HTTP, and browsers reconnect by themselves | One direction only |
| One reader for all streams, once a second | Push after each change | Nothing can be forgotten or arrive in the wrong order, and 2,000 streams need no more queries than one | An event is half a second late on average |
| Code finds the facts, AI only words them ([ADR-0009](docs/adr/ADR-0009-grounded-ai-support.md)) | Let the model answer | The text is checked against the facts. If a false status, number or cause is recognised, a fixed sentence takes over | Less free answers. The check knows patterns, so a false sentence in unusual words can pass |
| Ask one rider at a time | Ask several, the first one wins | The brief wants it, and no rider accepts in vain | A rider who does not answer costs 30 seconds |
| Take the place when the offer is made ([ADR-0005](docs/adr/ADR-0005-reserve-capacity-at-offer-time.md)) | Take it when the rider accepts | A rider is never offered more than they can carry | An unanswered offer blocks one place for 30 seconds |
| Plain SQL ([ADR-0003](docs/adr/ADR-0003-plain-sql-explicit-transactions.md)) | JPA and Hibernate | Locks and conditions decide here, and they can be read line by line | More SQL by hand |
| Signed tokens | Sessions in the database | No query for each request | A token cannot be called back before its 24 hours end |
| One application ([ADR-0001](docs/adr/ADR-0001-modular-monolith.md)) | Services | One transaction instead of messages between services. Packages keep the parts apart | Parts cannot be scaled one by one |

## What was measured

On a laptop with two cores that ran the application, the database and the load at the same time:

| Question | Result |
|---|---|
| 300 orders in 2 minutes, 100 riders | No rule broken in any run. First offer after 0.11 s, 95 of 100 within 0.20 s ([BENCH-0004](docs/benchmarks/BENCH-0004-dispatch-under-load.md)) |
| Positions | 500 a second, 95 of 100 under 6 ms ([BENCH-0003](docs/benchmarks/BENCH-0003-rider-pings-over-http.md)) |
| Live views | With 2,000 open, an event arrives at most 1.0 s after the ping in 95 of 100 cases ([BENCH-0006](docs/benchmarks/BENCH-0006-live-tracking.md)) |
| Memory of the whole server | 670 MB with 600 orders in 2 minutes and 200 riders, twice the expected load ([BENCH-0009](docs/benchmarks/BENCH-0009-memory-of-the-whole-system.md)) |
| A whole evening from outside | 200 orders and 100 riders, with orders, payments and accepts sent twice at the same moment: all delivered once ([TEST-0003](docs/testing/TEST-0003-simulator.md)) |
| The same load on the public server | 300 of 300 orders delivered, no rule broken, at most 42 % processor ([TEST-0003](docs/testing/TEST-0003-simulator.md)) |
| Automatic tests | 772 scenarios against a real PostgreSQL 19 ([TEST-0001](docs/testing/TEST-0001-test-overview.md)) |

What did not work, or less than expected, stands in the same documents. Two orders on one ride, for example, save 4 of 100 kilometres and no noticeable time ([BENCH-0008](docs/benchmarks/BENCH-0008-pairs-in-a-surge.md)).

## On the server

```mermaid
flowchart LR
    internet((Internet)) -- "443" --> caddy[Caddy<br/>HTTPS] --> app[Application] --> db[(PostgreSQL)]
```

Three containers on one small machine ([deploy/compose.yaml](deploy/compose.yaml)). Only Caddy can be reached from outside. Each container has a memory limit, starts again by itself, and keeps a limited log. The database is saved every night. Measured with these limits: 670 MB for all three with twice the expected load, and about 20 MB more for each 100 live views, so a server with 2 GB is enough ([BENCH-0009](docs/benchmarks/BENCH-0009-memory-of-the-whole-system.md)). Steps: [RUN-0004](docs/runbooks/RUN-0004-deployment.md).

How a new version gets there, what protects the machine and what happens when something breaks: [How we deploy](docs/DEPLOYMENT.md).

## Security

The whole strategy, with commands to try the attacks: [Security](docs/SECURITY_DESIGN.md). In short:

| Against | What we do | Where |
|---|---|---|
| Acting as somebody else | A signed token for each request, valid for 24 hours. One list says which role may call what; everything not in it needs a login | [SPEC-0001](docs/specs/SPEC-0001-auth-and-roles.md) |
| Looking at the orders of others | They answer 404, the same as an order that does not exist, so nobody can find out which numbers are real | [SPEC-0002](docs/specs/SPEC-0002-orders.md) |
| Forged payments | The signature covers the time and the raw body, and is compared in constant time. Older than 5 minutes is refused, a copy as well | [SPEC-0006](docs/specs/SPEC-0006-payment-webhook.md) |
| Stolen passwords | Only an Argon2id hash is stored. Unknown name and wrong password look the same | [SPEC-0001](docs/specs/SPEC-0001-auth-and-roles.md) |
| Harmful input | Every value has a type and a limit, bodies have a size limit, and all SQL uses parameters | [SPEC-0001](docs/specs/SPEC-0001-auth-and-roles.md) |
| Too many requests | A limit for each user, for questions and for open live views | [SPEC-0009](docs/specs/SPEC-0009-rate-limits.md) |
| Orders to the AI hidden in a question | The model decides nothing and sees only facts of the caller. Its text is checked before it is sent, which stops the false sentences the check knows | [SPEC-0007](docs/specs/SPEC-0007-ai-support.md) |
| Errors that tell too much | One format with a code. The cause is only in the log | [SPEC-0001](docs/specs/SPEC-0001-auth-and-roles.md) |

The test hook that creates users is open to everybody on the demo server, because the organisers need it. It is off unless switched on, and never creates an admin.

## When something fails

| What | What happens |
|---|---|
| A worker fails in the middle of a step | The transaction leaves nothing behind. That order pauses for 5 seconds, the others go on |
| The application stops | Orders and jobs are in the database and go on after the start. Live views reconnect and get the present state first |
| PostgreSQL does not answer | Nothing can be decided, so requests get 503 with `Retry-After` after 3 seconds. Nothing is half done |
| PostgreSQL crashes | Orders are safe. Positions are gone and come back with the next pings, within 5 seconds |
| One order is locked for long | Requests for it get 503 after 3 seconds, so that they do not use up the connections of all others |
| No rider is free | The order waits. It is tried again after 1, 2, 4, 8, then every 10 seconds, and shown as late to operations |
| A rider goes silent | After 60 seconds no new offers. An open offer runs to its end, then the next rider is asked. After accepting: see [known limits](#known-limits) |
| The payment arrives twice, or too late | It counts once. For an order that has ended, a refund is marked |
| The AI provider is slow or down | After 2.5 seconds the next model is asked too, after 6 seconds a fixed text answers from the same facts |
| One customer has a slow connection | Only that live view waits, and it is closed after 10 seconds |

## When the city grows

In this order, each with the sign that it is time. Steps 1 to 4 are plans and were not tried.

| | Change | Sign |
|---|---|---|
| 1 | A bigger machine for PostgreSQL, with a copy that can take over | One machine must no longer stop everything. This comes first for safety, not for speed |
| 2 | A second application. Orders, dispatch and live views work without a change, because every lock is in the database. Rate limits and the number of open live views then count for each one | The processor of the application is busy |
| 3 | Positions out of PostgreSQL, into Redis or a database for each city. The rest reaches them only through one interface, `LocationStore`. PostgreSQL would still decide who is free | More than about 1,000 pings a second |
| 4 | A broker instead of the job table, filled from the same transaction | Thousands of jobs a second. 50,000 orders a day are far from it |

## Known limits

- **One machine.** If it fails, everything stops until it is back. Orders are safe on its disk, positions come back after 5 seconds.
- **A second instance** of the application would work for orders and dispatch without a change, because all locks are in the database. The rate limits and the number of open streams would then count for each instance.
- **A rider who disappears after accepting** keeps the order. An admin can only cancel it.
- **The arrival time** is a straight line times 1.4 at 20 km/h, not a route on real streets.
- **The AI can still word something wrongly.** The check of its text knows patterns, not meaning. The status and the facts beside the text come from the database.
- **Login attempts are not limited.** The names and passwords are made by an admin, and the hash is slow on purpose.

What we would do next: replace a rider who has disappeared, and measure the arrival time against real rides.
