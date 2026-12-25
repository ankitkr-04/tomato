# Research: what we read, and where we decided otherwise

Before each large part we wrote down what we did not know, and had research reports made about it with AI tools: 16 in all, about dispatch, positions, queues, live tracking, payments, AI support, login, the server, Java, PostgreSQL and Redis.

**The reports are not proof.** They were written by AI, many name no source, and several numbers in them are models and not measurements. So we used them for ideas and for questions, and not for figures. The reports themselves are not in this repository. This page says what came out of them.

How sure we are is marked for each decision:

| Word | Means |
|---|---|
| **Measured** | A benchmark in this repository, with a script to repeat it |
| **Tested** | An automatic test forces the case |
| **Documented** | The official documentation says so, with a link |
| **Calculated** | Arithmetic with stated assumptions |
| **Reasoned** | An argument. Nothing was tried |

## Where we decided against the advice

| The advice | What we did | Why | How sure |
|---|---|---|---|
| Accept an offer with one conditional `UPDATE` that checks the end time. Several reports called this enough | Lock the order and the offer first, then check the time in a second statement | **It is wrong in one case.** When the `UPDATE` has to wait for a lock and the holder changes nothing, PostgreSQL does not check the time again, and an offer that is over was accepted ([DOM-0002](domain/DOM-0002-offer-lifecycle.md)) | Tested: `anAcceptThatWaitedUntilTheEndIsTooLate` |
| Redis for the positions | One table in PostgreSQL | Redis knows where riders are, but not who has a free place ([ADR-0002](adr/ADR-0002-postgresql-single-source-of-truth.md)) | PostgreSQL measured. Redis only documented and calculated, **never measured** |
| Positions in the memory of the application | The same table | The same gap, and empty after every new version. For a single server this is the strongest other option ([ADR-0002](adr/ADR-0002-postgresql-single-source-of-truth.md)) | Reasoned |
| A worker borrows a job for some seconds, and a second process takes back what was forgotten | One short transaction for each step | Our step calls no other system. After a crash the database takes everything back by itself ([ADR-0004](adr/ADR-0004-dispatch-queue-in-postgresql.md)) | Tested: a step that fails half-way leaves nothing |
| Give up on an order after 5 attempts | Never, for want of riders. The wait grows to 10 seconds | "Nobody is free" is not an error, and a paid order must not be forgotten ([SPEC-0004](specs/SPEC-0004-dispatch.md)) | Measured: the growing wait ([BENCH-0004](benchmarks/BENCH-0004-dispatch-under-load.md)) |
| Collect orders for 10 to 15 seconds, then match all of them at once | Offer each order at once | Every order would wait several seconds longer, and the brief wants a rider within seconds. When no rider is free, orders wait together anyway | Measured: first offer after 0.11 s ([BENCH-0004](benchmarks/BENCH-0004-dispatch-under-load.md)) |
| Offers of 15 seconds, and a search while the food is still cooking | 30 seconds, and only from READY on | The brief fixes both | The brief |
| Store payment events first, and let a worker apply them | Apply them before answering | That protects against slow work, and there is none. After a 200 the order is really accepted ([ADR-0008](adr/ADR-0008-synchronous-idempotent-webhook.md)) | Reasoned |
| Random tokens in the database, or tokens of 5 to 15 minutes | Signed tokens for 24 hours | The brief asks for JWT, and its test hook has no way to get a new one. The price: a token cannot be ended early ([SPEC-0001](specs/SPEC-0001-auth-and-roles.md)) | The brief |
| No Docker on a small server | Three containers | One file describes the server and runs the same on a laptop ([ADR-0015](adr/ADR-0015-one-server-with-containers.md)) | Measured: 670 MB with twice the expected load ([BENCH-0009](benchmarks/BENCH-0009-memory-of-the-whole-system.md)) |

## What we took from it

| Idea | Where it is now |
|---|---|
| A payment may be signed at most 300 seconds in the past **or in the future**. Otherwise a recorded request with a future time stays valid until then | [SPEC-0006](specs/SPEC-0006-payment-webhook.md) |
| A second rule for payments: one that counts for each order. Two events with different IDs can pay the same order | [SPEC-0006](specs/SPEC-0006-payment-webhook.md) |
| A provider that repeats an event signs it anew. Documented by [Stripe](https://docs.stripe.com/webhooks#replay-attacks) | [SPEC-0006](specs/SPEC-0006-payment-webhook.md) |
| A request waits 30 seconds for a database connection unless told otherwise. We doubted it, forced it, and it was true | [BENCH-0005](benchmarks/BENCH-0005-no-free-connection.md): 503 after 3 seconds |
| No index on the position, and free space in each page, so a ping changes only its own row | [ADR-0006](adr/ADR-0006-rider-locations-unlogged-table.md), measured in [BENCH-0001](benchmarks/BENCH-0001-nearest-rider-search.md) |
| A sign of life every 15 seconds, and no compression or buffering, or a proxy holds live events back | [SPEC-0005](specs/SPEC-0005-live-tracking.md) |
| For two orders on one ride, limit the delay of the second customer. "Close to each other" would also pair customers on opposite sides of the restaurant | [SPEC-0010](specs/SPEC-0010-pairs-and-surge.md) |
| Rules in code find the reason of a delay, not the AI, because models are weak at calculating with times | [SPEC-0007](specs/SPEC-0007-ai-support.md) |

## Settings that were left alone

Each of these is often recommended for speed. None was compared by us, so these are reasons, not results.

| Setting | Why not |
|---|---|
| Virtual threads for all requests | The limit is the database with 10 connections, not the threads. The web server works on 200 requests at once; without that limit more of them would wait for the same 10 connections. An open live view holds no thread anyway. Only **sending** to a live view uses a virtual thread, so that a slow client delays nobody else ([SPEC-0005](specs/SPEC-0005-live-tracking.md)) |
| More than 10 database connections | No load test ran short of them. When one order is locked, a larger pool is only full a little later ([BENCH-0005](benchmarks/BENCH-0005-no-free-connection.md)) |
| Another garbage collector than the default | No measurement pointed at it: 95 of 100 pings under 6 ms at 500 a second |
| A native image | It starts faster, but this server starts only for a new version. It needs a build of its own |

## What nobody has shown

- How much faster Redis or the memory of the application would be **here**. Probably faster for writing. By how much, we do not know.
- How often a search in a second store would find only full riders in a real city. The 35 % in [ADR-0002](adr/ADR-0002-postgresql-single-source-of-truth.md) is calculated for riders who are busy independently of each other.
