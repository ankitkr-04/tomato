---
id: BENCH-0005
title: A request that gets no database connection
type: benchmark
status: approved
visibility: public
summary: 15,000 orders in three bursts never caused it. One locked order or a stopped database did, 500 after 30 seconds. With a limit of 3 seconds the caller gets 503 and other requests stay usable.
code: [scripts/benchmarks/connection-limit.sh, scripts/benchmarks/connection-limit.js, src/main/java/com/indiaai/tomato/common/ApiExceptionHandler.java, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/NoDatabaseConnectionTests.java]
related: [SPEC-0001, SPEC-0002, ADR-0003, BENCH-0003, BENCH-0004]
supersedes: []
superseded_by: []
---

# Question

The application has 10 database connections. Can it really happen that a request finds none for 30 seconds and is then answered with 500, and what causes it?

# Expectation

Written before the first run.

The server works on at most 200 requests at once, so at most about 190 wait for a connection. If each request holds one for 15 ms, the last one waits 0.3 seconds, however many orders arrive. To wait 30 seconds, every request would have to hold its connection for about 1.6 seconds.

- **5,000 orders from 1,000 callers at once:** slow answers, up to a few seconds, but no 500.
- **150 changes of one locked order:** each holds a connection for 3 seconds until its own limit ends (503). Ten fit at a time, so after 30 seconds about 50 are left, and they get 500. Readers of another order wait as long, although nothing is wrong with theirs.
- **Database stopped:** a single request waits 30 seconds and gets 500.

# Decides

- If no situation leads to the 500 after 30 seconds, nothing is changed.
- If one does: a request waits 3 seconds for a connection, then it gets 503 with `Retry-After`. The script runs again after the change.

# Setup

| | |
|---|---|
| Machine | Laptop, Intel i3-8130U, 2 cores and 4 threads, 7.7 GB memory. Application, database and k6 share it |
| Software | Java 27 with a heap of 512 MB, `postgres:19` with the settings of `docker-compose.yml`, HikariCP 7.1.0 with 10 connections, Tomcat with 200 threads, k6 2.4.0 |
| Burst | 5,000 new orders from 1,000 callers, each sends the next one as soon as it has an answer. Three times, after a warm-up of 3,000 |
| Locked order | Another session locks one order for 45 seconds. 150 callers try to cancel it at the same moment; one second later 5 callers read another order |
| Outage | The database container is stopped, then one caller reads an order |
| Repeat with | `scripts/benchmarks/connection-limit.sh`, about two minutes |

# Results

24 December 2026. "Before" is commit `232832f`: 30 seconds, the default of HikariCP. "After" waits 3 seconds and answers 503.

| Situation | Before | After |
|---|---|---|
| Burst, 3 × 5,000 orders | All 201. Median 1.7 to 2.0 s, slowest 4.1 s | All 201. Median 1.8 to 2.2 s, slowest 5.0 s |
| Locked order, the 150 changes | 92 × 503, **58 × 500 after 30 s** | 150 × 503, slowest 6.1 s |
| Locked order, 5 readers of another one | 200, but only **after 29 s** | 200 after 2.3 s |
| Outage, one request | **500 after 30.0 s** | 503 after 3.0 s |
| First good answer after the database was back | 3 s | 1 s |

The locked order and the outage were run once before and once after the change.

# What failed or surprised us

- The expectation was right in all three situations.
- **The harm to others is the real problem.** The readers did nothing wrong, and one locked order made them wait for 29 seconds.
- **Two exceptions, not one:** with a transaction Spring throws `CannotCreateTransactionException`, without one `CannotGetJdbcConnectionException`. The first is not a `DataAccessException`, so our handler for database errors never saw it.
- The first version of the setting, `3s`, stopped the application at the start. HikariCP takes a number of milliseconds.
- Callers in the burst wait mostly outside: only 200 of 1,000 are worked on at a time. The limit of 3 seconds does not cover that part, which is why some answers took longer.

# What this does not show

- Which limit is best. 2, 4 or 5 seconds were not compared. 3 is chosen by reasoning: not below the lock limit of 3 seconds, far below the 30 seconds of an offer.
- A database that hangs without closing its connections. A request that is already in the middle of a query then waits longer than 3 seconds.
- Callers who repeat after 503. Here each caller sent one request.
- The laptop is not the server.

# Conclusion

Load alone does not cause it, an outage or a stuck lock does. So a request waits 3 seconds for a connection and then gets 503 `BUSY` with `Retry-After` (SPEC-0001). Measure again when the pool, the lock limit or the server changes.

# History

- 2026-12-24: expectation written, measured, changed, measured again.
- 2026-12-24: approved by the owner.
