---
id: SPEC-0008
title: Evaluation test hooks
type: spec
status: approved
visibility: public
summary: Exact contract of the endpoints and fields that automated tests rely on, and the rules of the hook that creates test actors.
code: [src/main/java/com/indiaai/tomato/evaluation, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/evaluation]
related: [SPEC-0001, SPEC-0002, SPEC-0003, SPEC-0004, SPEC-0006]
supersedes: []
superseded_by: []
---

# Goal and scope

Automated tests can create actors and drive the system. These shapes are fixed by the brief and must not change.

The first step (M1) delivers `POST /api/eval/actors`. The other shapes are listed here because tests rely on them; they arrive with their own features.

# Contract

- `POST /api/eval/actors` with `{"riders": n, "restaurants": n, "customers": n, "near": {"lat", "lng"}, "rider_capacity": 2}` returns `{"riders": [{"id", "token", "capacity"}], "restaurants": [{"id", "token"}], "customers": [{"id", "token"}]}` with status 200.
- `GET /api/riders/{id}/offers` returns `{"offers": [{"offer_id", "order_id"}]}`.
- Payment webhook as in SPEC-0006, with the webhook secret taken from deployment configuration.
- Order JSON includes `id`, `status` and `total`.

The brief does not state a status code for the hook. 200 is our choice.

# Preconditions and validation

| Field | Rule | When missing |
|---|---|---|
| `riders`, `restaurants`, `customers` | 0 to 1000 each | 0 |
| `rider_capacity` | 1 to 10 | 2 |
| `near` | Valid coordinates (SPEC-0001) | A configured city centre |

# Postconditions and state transitions

- All actors exist and their tokens work at once. Tokens are the same as from a login (SPEC-0001).
- Restaurants stand exactly at `near`. The answer names no positions, so a test that checks who is the nearest rider can only assume this point.
- Riders and customers get a random position within 2 km of `near` (configurable), so that distances and arrival times are realistic.
- The position of a rider counts as the first ping (SPEC-0003), so new riders are online for 60 seconds.
- All three lists are always present, empty if nothing was requested.

# Invariants

Created actors obey the same rules as any other user. The hook never creates an admin.

# Failure and retry behaviour

Not idempotent: each call creates new actors. When disabled, the endpoint behaves exactly like an unknown route: 401 without a token, 404 with one.

# Transactions and concurrency

One call creates all actors or none, in one transaction with batched inserts. Tokens are signed after the commit. Parallel calls do not affect each other.

# Authorization and visibility

`/api/eval/actors` issues tokens without authentication, as the brief requires. It is therefore **off by default** and enabled only with `TOMATO_EVAL_ENABLED=true`. While it is on, anyone who knows the address can create customers, restaurants and riders, so a deployment with the hook must not hold real data.

# Side effects and observability

A warning at startup when the hook is enabled. Each call logs the counts, never the tokens.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| The endpoint does not exist when disabled | It exists and answers 403 | The caller learns what is wrong | Tells strangers that the hook exists, and depends on a check at run time | No reason expected |
| One SQL statement per role for all actors | One insert per actor | Simplest code | Hundreds of round trips for a call with 450 actors | No reason expected |
| One transaction for the whole call | One transaction per role | Shorter transactions | A failure would leave half of the actors behind | No reason expected |
| Restaurants at `near`, riders and customers scattered | Everybody at `near` | Fully predictable | Every distance and arrival time would be zero | No reason expected |
| Restaurants at `near`, riders and customers scattered | Everybody scattered (built first) | Several restaurants of one call stand in different places | Nobody outside knows where the restaurant is. With one rider at `near` and another 1 km away, the other one is nearer in about 34 % of the calls, and a test would call that a wrong dispatch | The answer may name positions |
| Same token code as the login | Special test tokens | Can be told apart | The tests would exercise a path that real users never take | No reason expected |

# Acceptance tests

Over HTTP on PostgreSQL 19:

1. The brief's own request returns exactly the named fields, and no others, for each actor.
2. 100 riders, 50 restaurants and 300 customers in one call; all IDs differ.
3. Every returned token works on `GET /api/me` and shows the right ID and role; none can create accounts.
4. Omitted fields get the defaults. Counts of -1 and 1001, and a capacity of 0 and 11, give 400 and create nothing.
5. Restaurants are stored exactly at `near`, customers and riders within 2 km of it, and new riders are online at once.
6. A failure in the middle of the inserts leaves no actor behind.
7. With the setting absent: 401 without a token and 404 with one, the same bodies as for an unknown route.

# Open questions

None.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-23: defaults, limits, positions and test plan of the actor hook proposed. Not approved yet.
- 2026-12-23: the actor hook and its test plan approved by the owner. Seeded rider positions are still open and belong to SPEC-0003.
- 2026-12-23: rejected alternatives added; the contract is unchanged.
- 2026-12-23: implemented.
- 2026-12-24: the payment webhook exists (SPEC-0006).
- 2026-12-24: the owner agreed that the position of a new rider counts as the first ping. Built with SPEC-0003.
- 2026-12-24: new riders have a position, as agreed (SPEC-0003).
- 2026-12-25: restaurants stand exactly at `near` instead of within 2 km of it. Approved by the owner. The shape of the answer is unchanged.
