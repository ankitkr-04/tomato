---
id: BENCH-0003
title: Rider pings through the whole application
type: benchmark
status: approved
visibility: public
summary: On a laptop the endpoint answers 500 pings a second, a whole city, with 95 of 100 under 6 ms and no errors. From about 1,500 a second on, answers become irregular. A freshly started application is slow for its first seconds.
code: [scripts/benchmarks/rider-pings.sh, scripts/benchmarks/rider-pings.js]
tests: []
related: [SPEC-0003, ADR-0002, ADR-0006, ADR-0014, BENCH-0001]
supersedes: []
superseded_by: []
---

# Question

Does the location endpoint keep up with the pings of a whole city, and at which rate does it stop doing so?

# Expectation

Written before the first run.

- 100 riders with 20 pings a second, and 2,500 riders with 500 a second: no errors, 95 of 100 pings under 50 ms (SPEC-0003). We expect far less, about 5 ms and 15 ms.
- The limit on this laptop: about 2,000 to 3,000 pings a second. The processor should run out first, not the database, because a ping waits for no disk.
- Every ping leaves the index of the table untouched, as in BENCH-0001.

# Decides

- PostgreSQL stays the only store for positions if both loads stay within the target.
- If 500 a second misses it, we first look for the reason in our code and settings, and then consider Redis as ADR-0002 describes.

# Setup

| | |
|---|---|
| Machine | Laptop, Intel i3-8130U, 2 cores and 4 threads, 7.7 GB memory. Application, database and k6 share it |
| Software | Java 27 with a heap of 512 MB and otherwise default settings, `postgres:19` with the settings of `docker-compose.yml` and its files on the real disk, k6 2.4.0 |
| Application | Started from the jar without a profile, like a server. 10 database connections |
| Data | 100 or 2,500 riders from the evaluation hook. Each pings in turn, so with 500 pings a second everyone pings every 5 seconds |
| Ping | Random position within about 5 km, with the time of the phone, through login check, validation and database |
| Load | A fixed number of requests a second, sent whether or not earlier ones were answered. 10 seconds of warm-up, then three runs of 10 seconds. At most 200 requests wait at the same time; what cannot be sent then counts as "not sent" |
| Repeat with | `scripts/benchmarks/rider-pings.sh 100:20 2500:500 2500:1000 2500:1500 2500:2000` (riders:pings a second) |

# Results

2026-12-24. Middle of three runs, range in brackets, milliseconds. No ping failed in any run.

| Riders | Pings a second | Median | 95 of 100 under | 99 of 100 under | Not sent |
|---|---|---|---|---|---|
| 100 | 20 | 8.8 (8.1–10.1) | 11.1 (10.7–14.1) | 13.7 (13.7–18.0) | 0 |
| 2,500 | 500 | 1.4 (1.3–1.6) | 4.1 (3.9–5.5) | 8.4 (7.8–14.6) | 0 |
| 2,500 | 1,000 | 0.9 (0.9–0.9) | 2.3 (2.1–2.3) | 8.5 (6.3–20.8) | 0 |
| 2,500 | 1,500 | 1.1 (1.0–1.6) | 24.5 (12.1–54.1) | 79.0 (26.6–102.0) | 0 to 177 of 15,000 |
| 2,500 | 2,000 | 1.1 (1.1–1.4) | 22.1 (13.4–40.9) | 63.2 (28.3–89.4) | 0 to 70 of 20,000 |

- **Index:** 100 % of the pings left it untouched.
- **Size:** table and index grew to 1.9 MB after about 160,000 pings.
- **Processor:** at 1,000 pings a second the application used about half of one of the four processors. PostgreSQL and k6 needed the rest of the load.

## The first seconds after a start

The 10 seconds of warm-up at 500 pings a second, right after the start of the application, in a separate run: median 115 ms, 95 of 100 under 315 ms, and 708 of 5,000 pings not sent. Java compiles the code while it is already under load. In the table above the application had handled 20 pings a second before, and its warm-up was much milder (24 ms).

# What failed or surprised us

- **The first measurement missed the target, and the first explanation was wrong.** Run 1 had 56.6 ms and 204 pings not sent. A cold application looked like the reason, but the same happened again when it was warm. The cause was our script: run 1 started while the warm-up was still ending, so k6 had to wake new users, and each of them first read the list of 2,500 riders. With a gap of three seconds between the runs it disappeared.
- **20 pings a second are answered more slowly than 1,000.** With little to do, the processor saves energy and Java has compiled less of the code. So a slow answer on a quiet system is no sign of overload.
- **The limit was expected at 2,000 to 3,000 a second; it is irregular from 1,500 on.** In an earlier attempt with 2,000 a second only 1,360 to 1,660 were sent, and 95 of 100 took up to 237 ms. The laptop is then full, and k6 takes part of it.

# What this does not show

- The server. It has other processors, and pings arrive through the internet and a proxy.
- Pings while orders are dispatched and customers watch. That follows with dispatch and tracking.
- The exact limit of the application, because k6 runs on the same machine.

# Conclusion

Both loads stay far inside the target, so PostgreSQL remains the only store for positions. The expected load of the test is 20 pings a second and a whole city sends about 500; the laptop handles twice that without strain. Redis is not needed for speed.

Before a demonstration or a test, a freshly started application should get some requests first.

Measure again together with dispatch, and on the server.

# History

- 2026-12-24: measured with the code of the commit that adds this document.
- 2026-12-24: approved by the owner.
