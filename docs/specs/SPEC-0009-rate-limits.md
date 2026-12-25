---
id: SPEC-0009
title: Rate limits
type: spec
status: approved
visibility: public
summary: How many requests one user may send, how a client learns that it is too fast, and why the limits are higher than a real application needs.
code: [src/main/java/com/indiaai/tomato/limits, src/main/java/com/indiaai/tomato/common/ApiException.java, src/main/java/com/indiaai/tomato/common/OpenApiConfig.java, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/limits, src/test/java/com/indiaai/tomato/common/RetryAfterTests.java]
related: [SPEC-0001, SPEC-0005, SPEC-0007, BENCH-0003, TEST-0003]
supersedes: []
superseded_by: []
---

# Goal and scope

A client that sends too much, by mistake or on purpose, must not slow down everybody else. Rate limiting is a bonus of the brief.

In scope: every request with a login token.

Out of scope: open routes (see "Which requests count"), attacks from many machines, which belong in front of the application, and open streams, which SPEC-0005 already limits.

# Contract

Each user has two limits:

| Limit | At once (burst) | Then | Counts |
|---|---|---|---|
| User | 600 | 300 a second | Every request with a token |
| Question | 60 | 30 a minute, one every 2 seconds | `POST /api/support/ask`, in addition to the first limit |

A request over the limit gets 429 in the format of SPEC-0001, and nothing is read or changed:

```
HTTP/1.1 429
Retry-After: 2
Content-Type: application/problem+json

{"type": "about:blank", "title": "Too Many Requests", "status": 429,
 "detail": "You are sending too many requests. Wait for the seconds in Retry-After.",
 "code": "TOO_MANY_REQUESTS"}
```

`Retry-After` is the exact wait until the next request is allowed, rounded up to whole seconds. `TOO_MANY_STREAMS` (SPEC-0005) has the same status and no `Retry-After`, because waiting does not close a stream.

## Which requests count

- Requests with a valid token count for the user, not for the token. A second login does not help.
- A refused request does not count, so a client that keeps trying is not locked out for longer.
- A request that fails, such as 400 or 404, counts: it costs work too. One that is refused earlier because of its role (403) does not reach the limit.
- A tracking stream counts once, when it opens.
- Open routes never count: login has its own protection (two password checks at once, SPEC-0001), the payment provider must always get through and is known by its signature, and the evaluation hook, documentation and health have no user.

## Settings

`tomato.limits.user` and `tomato.limits.question`, each with `requests`, `per` and `burst`. `requests: 0` switches a limit off. All stand in `.env.example`.

**Why these numbers.** The test of the brief has 300 orders. In the worst fair case one customer owns all of them, creates them at the same moment, sends each twice to check that a repeat is harmless (600 at once), and then reads each once a second (300 a second). That must work. It is also a limit that protects: one server starts to struggle at about 1,500 requests a second (BENCH-0003), so one user can take a fifth of it. A public application would allow a person about 10 a second; that is one line in the settings.

Questions: the two main free models answer 15 a minute and 500 a day each, for all users together, and nobody types faster than one question in two seconds. The burst is 60 because a test program may ask all its questions as one customer, as our own test with 60 questions could (TEST-0002). The first value, 30, refused our automatic tests, which do exactly that; it showed that the organisers' tests could be hit too.

# How it works

The algorithm is GCRA, the generic cell rate algorithm. It needs one number for each user: until when the user has booked.

1. Each request books a slot. At 300 a second a slot is 3.3 ms long.
2. The slot starts now, or behind the slots that are already booked.
3. A user may be ahead of the clock by one burst of slots. Beyond that the request is refused, and the difference is the wait.

Time passes by itself, so nothing has to be reset or refilled. A user whose booked time has passed is the same as an unknown one, so once a minute those entries are removed.

# Preconditions and validation

The application does not start when `requests` is negative, or `per` or `burst` is not positive.

# Postconditions and state transitions

A refused request changes nothing. In particular its `Idempotency-Key` is not used up, so the client can send the same order again.

# Invariants

In any period a user gets at most the burst plus what the rate allows for that period, also with parallel requests.

# Failure and retry behaviour

The limits live in the memory of the application. A restart forgets them, which gives each user one more burst. There is no store that could fail.

# Transactions and concurrency

`ConcurrentHashMap.compute` runs once at a time for each user, so two requests cannot take the last slot together. Different users do not wait for each other. The limit is checked before a transaction or a database connection exists.

# Authorization and visibility

The user comes from the verified token (SPEC-0001). The answer tells nothing about others.

# Side effects and observability

Each refusal is a DEBUG line with role and user ID. Not higher: a client that sends too much would otherwise fill the log as well.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| GCRA | A counter for each full second or minute | Easiest to explain | Twice the limit passes around the change of the minute: all at its end, all at the next start | No reason expected |
| GCRA | A list of the last request times | Exact | Stores up to 600 times for each user | No reason expected |
| 40 lines of our own | The library Bucket4j | Tested by many, works with Redis | A dependency for one calculation that has to be explained anyway | Limits must be shared between servers |
| In memory | Redis or PostgreSQL | One limit over several servers, survives a restart | There is one server (ADR-0001). A query for each request would cost more than many of the requests it protects against | There is a second server |
| One user is one key | The IP address | Also covers requests without a login | A whole office or mobile network shares one address, and so does the test program of the organisers | Never as the only key |
| Inside the application | The proxy in front of it | Refuses before Java does any work | It sees addresses, not users. As an addition it would help against floods without a login | The server is attacked |
| After the login, in Spring MVC | A filter in the security chain | Also counts requests with a wrong role | The interceptor leaves the security configuration as it is, knows the user, and its error takes the normal way | Many refused requests become a load |
| The same limit for each role | More for riders and restaurants, less for customers | Closer to real use | The limit is already far above every role's need, and three more values would have no measured reason | Limits are lowered for real users |
| 429 for too many questions | The fixed text of SPEC-0007 | The caller still gets an answer | The caller would not learn that it is too fast, and each answer still reads the database | Users complain |
| Only `Retry-After` | The headers `RateLimit` and `RateLimit-Policy` as well | A client can slow down before it is refused | Still a draft whose fields have changed between versions | It becomes a standard |
| Login attempts are not limited for each user (owner) | For example 10 a minute | Harder to guess a password | Few accounts have a password at all: the admin and users an admin has created. Test users get a token directly. A limit on the name alone lets a stranger lock the admin out. Passwords have at least 12 characters, and only two checks run at a time. **Price:** slow guessing stays possible, so the admin password on a server must be long and random | People can sign up themselves. Then by name and address together |

# Acceptance tests

*Unit* tests have a clock of their own.

1. *Unit:* after the burst one request passes for each slot; the named wait is exact, one millisecond before its end is too early.
2. *Unit:* in one second of constant requests exactly burst plus rate pass.
3. *Unit:* a steady client below the rate is never refused; an hour of silence gives one burst back, not more.
4. *Unit:* 8 threads with 40,000 requests at a clock that stands still: exactly the burst passes.
5. *Unit:* users are independent; only users without a booked slot are forgotten.
6. *Unit:* 0 switches a limit off; impossible values stop the start.
7. HTTP: one request more than the burst gets 429 in the common format with `Retry-After`; another user is not affected.
8. HTTP: a new token of the same user does not help.
9. HTTP: a refused order does not exist.
10. HTTP: questions have a limit of their own; other requests of that user still work.
11. HTTP: a stream counts once, also when it ends.
12. HTTP: health, webhook, evaluation hook and requests without a token are never refused with 429.
13. By hand, with the limits as delivered: the simulator with 300 orders, all from one customer and one restaurant, gets no 429 (TEST-0003). A client without any pause gets exactly what the limit allows, and a second user beside it is not refused.
14. *Unit:* the wait is rounded up, so a wait of 3 ms becomes 1 second and not 0.

# Open questions

None.

# History

- 2026-12-25: drafted and implemented. The owner asked for rate limiting; this document waits for the approval.
- 2026-12-25: approved by the owner as built, without a limit on login attempts.
