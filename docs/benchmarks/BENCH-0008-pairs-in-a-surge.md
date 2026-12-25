---
id: BENCH-0008
title: Two orders on one route in a surge
type: benchmark
status: approved
visibility: public
summary: With scarce riders and few restaurants, pairs save 4 of 100 kilometres; customers do not get their food noticeably sooner. No rule broken in ten runs. Pairs stay on, because they do no harm.
code: [scripts/benchmarks/pairs.sh, scripts/benchmarks/audit.sql, simulator.py]
tests: []
related: [SPEC-0010, SPEC-0004, BENCH-0004, TEST-0003, DOM-0003]
supersedes: []
superseded_by: []
---

# Question

When riders are scarce, does the customer get the food sooner if a second order goes to a rider who is already collecting at the same restaurant?

# Expectation

Written before the first run.

- **Scarce riders, 5 restaurants:** riders ride 20 of 100 kilometres less, and half of the customers wait at least 10 of 100 less from ready to delivered. The slowest orders are not slower, because the queue is served faster.
- **Scarce riders, 20 restaurants:** fewer pairs, because two orders of one restaurant must be ready at nearly the same time. A smaller gain in the same direction.
- **Enough riders:** no or almost no pairs, no difference.
- No rule broken in any run.

# Decides

- Better in kilometres and in the median, and the slowest not clearly worse: pairs stay switched on by default.
- Otherwise they are switched off by default, and SPEC-0010 says so.

# Setup

| | |
|---|---|
| Machine | Laptop, Intel i3-8130U, 2 cores and 4 threads, 7.7 GB memory. Both applications, the database and both simulators share it |
| Software | Java 27 with a heap of 512 MB for each application, `postgres:19` with the settings of `docker-compose.yml` and its files on the real disk |
| Evening | 100 orders in 40 seconds in waves of 10, riders with 2 places who answer every offer, 30 times as fast as in real life |
| Places | All restaurants in one place, customers up to 2 km around it |
| Comparison | The same evening at the same moment, once without and once with pairs, each with its own application and database. So the computer is equally busy for both |
| Check | `scripts/benchmarks/audit.sql` over all offers and events, and the rules of the simulator |
| Repeat with | `scripts/benchmarks/pairs.sh` |

# Results

25 December 2026. Times and kilometres are those of real life.

| Evening | Pairs | Offers because of the route | Rides with two orders | Kilometres | Ready until delivered, median | 95 of 100 within | Longest |
|---|---|---|---|---|---|---|---|
| 25 riders, 5 restaurants, seed 1 | off | 0 | 8 | 362 | 25.9 min | 42.9 | 51.2 |
| | on | 10 | 20 | 345 | 25.5 min | 43.8 | 49.5 |
| seed 2 | off | 0 | 6 | 366 | 27.3 min | 41.8 | 51.1 |
| | on | 12 | 20 | 340 | 24.9 min | 44.3 | 53.1 |
| seed 3 | off | 0 | 14 | 350 | 24.3 min | 43.9 | 47.9 |
| | on | 2 | 11 | 351 | 25.2 min | 42.2 | 46.5 |
| **Average of the three** | off | 0 | 9 | **359** | **25.8 min** | 42.9 | 50.1 |
| | on | 8 | 17 | **345** | **25.2 min** | 43.4 | 49.7 |
| 25 riders, 20 restaurants | off | 0 | | 372 | 25.9 min | 45.9 | 50.8 |
| | on | 2 | | 367 | 25.8 min | 43.4 | 49.5 |
| 100 riders, 5 restaurants | off | 0 | | 336 | 17.4 min | 28.5 | 33.0 |
| | on | 0 | | 340 | 18.0 min | 28.6 | 33.0 |

**Rules:** no rule broken in any of the ten runs, every order delivered once, every audit count 0. All offers because of the route were accepted.

# What failed or surprised us

- **The gain is much smaller than expected:** 4 of 100 kilometres instead of 20, and no clear gain in time.
- **How large chance is:** the last evening had no pair at all in both runs, so they played by the same rules, and still differed by 0.6 minutes and 4 kilometres. The gain in time of 0.6 minutes is therefore no proof of anything. The 14 kilometres are more than chance showed here, but they are three evenings.
- **Why so few pairs:** a second order fits only while the rider is still on the way to the restaurant, and with customers spread evenly around it only 43 of 100 pairs of customers are within the 6 minutes (calculated with 200,000 random pairs).
- **Without the rule riders already carry two orders of one restaurant by chance,** because the nearest rider with a free place is often the one who is there. The rule only adds to that.

# What this does not show

- Real cities have streets with many restaurants and quarters with many customers. There more orders lie on one way. We did not look for an evening that makes our feature look good.
- Riders in the simulator answer within a second.
- Three evenings are few. A difference of a minute cannot be seen with them.

# Conclusion

Pairs do what they should: they appear only when riders are scarce, they break no rule and nobody waits longer. They save a little way and no noticeable time.

By the rule in "Decides" the result is not good enough to be sure of a gain. **The owner decided to leave them on:** they do no harm and save some kilometres, and `TOMATO_DISPATCH_PAIRING_ENABLED=false` turns them off without any other change. We do not claim that customers are served faster.

# History

- 2026-12-25: expectation written, then measured. The owner decided on the default after reading the results.
- 2026-12-25: approved by the owner.
