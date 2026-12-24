---
id: BENCH-0006
title: Live tracking with many open streams
type: benchmark
status: approved
visibility: public
summary: Events arrive 1.0 second after a ping at the 95th percentile, with 300 streams and with 2,000. A stream costs 55 to 100 KB of heap, more than expected. Reading once a second stays.
code: [scripts/benchmarks/tracking.sh, scripts/benchmarks/tracking.py, src/main/java/com/indiaai/tomato/tracking]
tests: []
related: [ADR-0007, SPEC-0005, BENCH-0003]
supersedes: []
superseded_by: []
---

# Question

How late do events arrive when 300 customers watch their orders and 100 riders move, and what does an open stream cost? Does it still hold at 2,000 streams, the limit in our settings?

# Expectation

- 300 streams: a ping arrives after 0.5 seconds in the middle and 1.0 second at the 95th percentile, because one refresh a second decides and the queries take some milliseconds. Longest 1.2 seconds.
- 2,000 streams: median 0.55, longest 1.5 seconds. All 2,000 deliveries at once: longest 2 seconds.
- Less than 50 KB of heap for each stream. Below 15 % of one core at 300 streams.
- Stopping with no open stream: about a second.

# Decides

If the 95th percentile is above 2 seconds at 300 streams, or grows strongly at 2,000: push changes instead of reading, or lower `max-streams`. Otherwise reading once a second stays (ADR-0007).

# Setup

| | |
|---|---|
| Machine | Laptop, Intel i3-8130U, 2 cores and 4 threads, 7.7 GB memory. Application, database and the clients share it |
| Software | Java 27 with a heap of 512 MB, `postgres:19` with the settings of `docker-compose.yml` |
| Streams | Each follows its own order on its way, one open connection for each. 300 customers, so 1 or 6 to 7 streams for each |
| Riders | 100, each sends a position every 5 seconds: 20 a second. With 300 streams a rider has 3 orders, with 2,000 streams 20 |
| Delay of a position | From `received_at` to the moment the client has read the event. Same machine, same clock |
| Delivery | One statement delivers all orders at once, the worst moment for a refresh |
| Heap | After a forced collection, before the streams open and again with all of them open |
| Processor | Time used by the application, including the 20 positions a second |
| Repeat with | `scripts/benchmarks/tracking.sh`, about three minutes |

# Results

24 December 2026. One run of the script, then a second one with a full minute, as SPEC-0005 asks (`tracking.sh 300:15 300:60`). The first step only warms the application up; the warm-up of the second run is left out.

| | Warm-up, 300 | 300 | 300 | 300 | 2,000 | 300, one minute |
|---|---|---|---|---|---|---|
| Event after a ping, median | 0.54 s | 0.47 s | 0.49 s | 0.54 s | 0.53 s | 0.51 s |
| 95th percentile | 0.99 s | 0.99 s | 0.96 s | 0.98 s | 1.04 s | 0.97 s |
| Longest | 1.06 s | 1.03 s | 1.03 s | 1.05 s | 1.18 s | 1.05 s |
| All delivered at once, longest | 0.43 s | 0.37 s | 0.31 s | 0.41 s | 1.14 s | 1.06 s |
| Heap for each stream | 112 KB | 55 KB | 54 KB | 54 KB | 101 KB | 54 KB |
| Processor, share of one core | 52 % | 33 % | 20 % | 17 % | 30 % | 25 % |

- No event was lost: every stream got its first state and the delivery, and the server ended every stream. No position was refused.
- Stopping the application with no open stream took 0.13 seconds.
- "All delivered at once" depends on how soon after the change the next refresh comes, so anything up to about a second is chance.
- Database time for a refresh, all steps of the first run together: 0.5 ms for the positions, 18.6 ms for orders and events (longest 102 ms).

The second query was looked at alone, in a separate database with the same number of rows:

| Orders | Without statistics | With statistics |
|---|---|---|
| 300 | 3.7 ms | 2.6 ms |
| 2,000 | 12.2 ms | 22.9 ms |

It uses the primary keys and needs about 0.01 ms for each order. The number of orders makes the time, not a bad plan, so nothing was changed.

# What failed or surprised us

- **The delay is the interval, as expected.** A change waits half a second on average for the next refresh. Everything else adds little, also at 2,000 streams.
- **Heap: the expectation was wrong.** 55 KB instead of less than 50 at 300 streams, and 101 KB at 2,000. We did not look for the cause of the difference. 2,000 streams therefore need about 200 MB of the 512 MB.
- **Processor: the expectation was missed.** 17 to 33 % at 300 streams instead of less than 15 %, falling from step to step while Java still compiles. The share for the 20 positions a second is included and was not measured apart.
- Stopping took 0.13 seconds, not one.

# What this does not show

- Slow clients or a mobile network. A client that does not read is covered by a test, not by this run.
- More than a minute with the same streams, so no slow growth of memory.
- The laptop is not the server. Clients on the same machine take processor time from the application.

# Conclusion

The 95th percentile is 1.0 second and hardly grows from 300 to 2,000 streams, far below the 2 seconds that would have changed the design. Reading once a second stays (ADR-0007), and so does `max-streams` of 2,000: it fits into a heap of 512 MB, but a much higher value would not. Measure again on the server, and before raising the limit.

# History

- 2026-12-24: expectation written, measured, plan of the slower query checked, one minute with 300 streams added.
- 2026-12-24: approved by the owner.
