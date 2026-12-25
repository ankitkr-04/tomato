---
id: BENCH-0004
title: Dispatch under load
type: benchmark
status: approved
visibility: public
summary: 100 riders and 300 orders in 2 minutes, no rule broken in any run. First offer after 0.11 s, 95 of 100 within 0.20 s. A thousand orders waiting where no rider is delayed new ones by 4.4 s; with waits that double it is 0.5 s.
code: [scripts/benchmarks/dispatch.sh, scripts/benchmarks/dispatch.js, scripts/benchmarks/audit.sql]
tests: []
related: [SPEC-0004, ADR-0004, ADR-0005, DOM-0002, DOM-0003, BENCH-0001, BENCH-0003]
supersedes: []
superseded_by: []
---

# Question

Do 100 riders and 300 orders in 2 minutes work without a double assignment and without a rider above capacity, and how long does an order wait for its first offer?

# Expectation

Written before the first run.

- **Every step:** no rule broken, no wrong answer, every order delivered in the end.
- **300 orders in 120 seconds:** the first offer after about 0.1 seconds, 95 of 100 within 0.3 seconds, because a worker looks every 200 ms. Accepted after about 0.7 seconds, because riders look once a second. Roughly one order in ten meets a rider who never answers and needs 30 seconds more, some of them 60.
- **300 orders in 10 seconds:** 200 places for 300 orders, so about 100 orders wait for a delivery that ends. The longest wait for a first offer is about 20 seconds.
- **300 orders in 30 seconds, while 1,000 orders wait where no rider is:** each of the 1,000 searches again every second. Two workers probably manage 400 to 600 steps a second, so this is more than they can do, and the new orders wait behind them for one to three seconds.
- Position pings stay under 50 ms for 95 of 100.

# Decides

- A broken rule: nothing else matters until it is fixed.
- First offers later than about 2 seconds in the first step: more workers or a shorter pause.
- If abandoned orders delay new ones by more than a second: growing retry delays (`multiplier` above 1) or a rule that gives new orders priority.

# Setup

| | |
|---|---|
| Machine | Laptop, Intel i3-8130U, 2 cores and 4 threads, 7.7 GB memory. Application, database and k6 share it |
| Software | Java 27 with a heap of 512 MB, `postgres:19` with the settings of `docker-compose.yml` and its files on the real disk, k6 2.4.0 |
| Application | Started from the jar without a profile, like a server. Two dispatch workers, default settings of SPEC-0004 |
| People | 100 riders with 2 places each, 20 restaurants, 50 customers, all within 2 km of one point. 10 of the riders never accept |
| Order | Placed, paid with a signed event and reported ready through the real endpoints |
| Rider | Position every 5 seconds, looks for offers about once a second, sends each accept twice at the same moment, picks up after 5 seconds and delivers 10 seconds later |
| Check | SQL over all offers and order events afterwards, see `audit.sql`. It also looks into the past: two riders for one order, or a rider above capacity, at any moment |
| Repeat with | `scripts/benchmarks/dispatch.sh 300:120 300:10 300:30:1000` (orders:seconds:abandoned orders) |

# Results

24 December 2026, three rounds of all three steps, each round with a new database. The tables show the middle value of the three rounds.

**Rules:** in every round 0 orders with two live offers, 0 offered to two riders at the same time, 0 accepted twice, 0 accepted after the end, 0 riders above their capacity at any moment, 0 wrong loads. 2,707 orders and 2,929 offers in total, no wrong answer.

| Seconds | 300 orders in 120 s | 300 orders in 10 s | 300 in 30 s, 1,000 abandoned |
|---|---|---|---|
| Ready to first offer, median | 0.11 | 0.17 | **4.38** |
| 95 of 100 within | 0.20 | 12.23 | 4.71 |
| Longest (of all rounds) | 0.31 | 14.25 | 6.78 |
| Ready to accepted, median | 0.69 | 1.02 | 4.88 |
| 95 of 100 within | 30.77 | 30.49 | 37.87 |
| Longest (of all rounds) | 61.38 | 60.86 | 73.24 |

| Milliseconds, 95 of 100 within | 300 orders in 120 s | 300 orders in 10 s | 300 in 30 s, 1,000 abandoned |
|---|---|---|---|
| Position ping | 13.3 | 8.2 | 7.0 |
| List of offers | 8.7 | 6.5 | 6.0 |
| Accept, always sent twice at once | 33.3 | 34.4 | 31.2 |
| Order ready | 25.0 | 21.8 | 20.1 |
| Application, share of one of 4 processors | 48 % | 32 % | 38 % |

The accept times above 30 seconds are the riders who never answer: 30 seconds for each of them.

# What failed or surprised us

- **Abandoned orders hurt more than expected:** 4.4 seconds instead of one to three. An abandoned order is searched again one second after its last search, and new orders stand in the same line. A delay of 4.4 seconds means that the two workers manage about 190 steps a second, not the 400 to 600 we had assumed (calculated from the delay, not counted).
- **In the burst the longest wait was 14 seconds, not 20.** Places became free sooner than we had calculated.
- **One order of the third burst was not delivered when the step ended.** It had been offered. Most likely the time was too short: 13 seconds until a place is free, two silent riders and the ride take almost 90 seconds, and the step ends after 85. Its database was gone when we noticed, so this is not proven. One more burst with 140 seconds delivered every order.
- **That extra burst did not reach its load:** it was the first step after a start, 95 of 100 "order ready" requests took up to 155 ms, and k6 left out 8 of 300 orders. The rounds above began with the slow step, so their burst met a warm application. The slow first seconds are known from BENCH-0003.
- In the third round 1 of 100 pings took longer than 191 ms, against 28 and 32 ms in the others. The laptop was also used for other work.
- Before the first round the finish time was raised to 75 seconds, because a trial run ended with an order on its way.

# What this does not show

- The laptop is not the server, and k6 takes processor time from the application.
- All riders are close together. The search over a whole city is in BENCH-0001.
- No open tracking streams, no AI questions, no restart in the middle.
- Only two workers and a pause of 200 ms were measured.

# Conclusion

The task of 100 riders and 300 orders in 2 minutes is met without a single broken rule, and with half of one processor. Workers and pause stay as they are.

By the rule in "Decides", abandoned orders needed a remedy: see the second run.

# Second run: waits that double

24 December 2026, `multiplier: 2`, so 1, 2, 4, 8 and then always 10 seconds between two searches for an order. Everything else as above, three rounds. The expectation: 1,000 abandoned orders ask for only about 100 searches a second, so the delay disappears, and orders that wait for a full rider get a freed place a little later.

| Seconds from ready to the first offer | Fixed, 1 s | Doubling, up to 10 s |
|---|---|---|
| 1,000 abandoned orders: median | 4.38 | **0.54** (0.42 to 0.86) |
| 95 of 100 within | 4.71 | 3.45 |
| 300 orders in 10 s, all riders full: median | 0.17 | 0.20 (0.17 to 0.78) |
| 95 of 100 within | 12.23 | **15.60** |

No rule was broken: all seven checks 0 in each round, 1,802 orders.

- **The delay is much smaller but not gone.** Right after the 1,000 orders arrive, their waits are still short, and they come back in waves.
- **The price is real:** when all riders are full, the last orders wait about 3 seconds longer, because an order may be asleep when a place becomes free.
- The burst was the first step after a start this time, so its times in milliseconds are worse than above and cannot be compared. In one round 3 orders were not sent.

**Doubling is now the default.** Orders without any rider nearby never go away by themselves, so on a server that runs for weeks they add up and would slow down everybody. Three seconds more in a rush that fills every rider is the smaller harm. To try the other way: `TOMATO_DISPATCH_RETRY_MULTIPLIER=1`.

# Third run: with pairs of orders

25 December 2026, after two orders on one route were added (SPEC-0010), which gives every step of a worker one more query. One round, everything else as in the second run.

| | 300 orders in 120 s | 300 orders in 10 s |
|---|---|---|
| Ready to first offer: median, 95 of 100 within, longest | 0.10 s, 0.20, 0.24 | 0.18 s, 15.68, 15.81 |
| Ready to accepted, median | 0.65 s | 1.05 s |
| Position ping, 95 of 100 within | 17.7 ms | 12.1 ms |
| Accept, 95 of 100 within | 39.1 ms | 50.6 ms |
| Application, share of one of 4 processors | 58 % | 41 % |

All seven checks 0, 601 orders and 658 offers, no wrong answer. **The first offer is as fast as before.** The application needs a little more of the processor.

# History

- 2026-12-24: expectation written, then measured.
- 2026-12-24: second run with waits that double.
- 2026-12-24: approved by the owner.
- 2026-12-25: third run with pairs of orders.
