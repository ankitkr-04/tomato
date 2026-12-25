---
id: BENCH-0011
title: What the admin overviews cost with many old orders
type: benchmark
status: draft
visibility: public
summary: Two statements behind the admin overviews have no matching index. What they cost with 10,000 to 1,000,000 orders, and what an index would change.
code: [scripts/benchmarks/admin-overviews.sh, src/main/java/com/indiaai/tomato/orders/OrderRepository.java, src/main/java/com/indiaai/tomato/dispatch/OfferRepository.java]
tests: []
related: [SPEC-0007, SPEC-0010, BENCH-0010]
supersedes: []
superseded_by: []
---

# Question

Two statements have no index that fits: the unfinished orders for the overview of delays, and the pairs of the last hour for the overview of a surge. Do they need one?

Only an admin opens these overviews. Dispatch, tracking and orders do not use the two statements.

# Expectation

Written before the first run.

- **10,000 orders:** both under 5 ms.
- **100,000 orders,** two full days: both between 10 and 40 ms.
- **1,000,000 orders,** twenty days: both between 100 and 400 ms, because PostgreSQL reads past all finished rows.
- **With an index:** under 1 ms, whatever the number of orders.

# Decides

An index is added when a statement takes more than 50 ms with 100,000 orders. Below that it stays as it is, because every index makes writing more expensive.

# Setup

| | |
|---|---|
| Machine | Laptop with 2 cores (4 threads) |
| Software | PostgreSQL 19 in a container with 1 GB, the settings of `docker-compose.yml`, all migrations up to V7 |
| Data | 50,000 orders a day. The newest 500 are unfinished, the others delivered. 1.3 offers for each order, every tenth order was given as a pair |
| Load | One connection. One warm-up, then five runs for each number |
| Repeat with | `scripts/benchmarks/admin-overviews.sh` (about one minute) |

# Results

25 December 2026. Middle value of five runs, range in brackets, in milliseconds.

| Orders | Unfinished orders, today | With a trial index | Pairs of the last hour, today | With a trial index |
|---|---|---|---|---|
| 10,000 | 4.3 (3.4 to 6.8) | 0.08 | 1.9 (1.1 to 3.3) | 0.18 |
| 100,000 | 26.5 (22.8 to 50.8) | 0.10 | 11.2 (10.6 to 23.2) | 0.16 |
| 1,000,000 | 182 (166 to 380) | 0.11 | 90 (90 to 98) | 0.23 |

- **Unfinished orders:** PostgreSQL walks along the primary key from the oldest order and drops every finished one until it reaches the first unfinished.
- **Pairs:** it reads the whole table of offers.
- **Size of the trial indexes** with 1,000,000 orders: 32 kB for the unfinished orders, 2.2 MB for the pairs.

# What failed or surprised us

- The pairs with 1,000,000 orders took 90 ms, a little less than expected. PostgreSQL divided the work between three processes.
- One of the five runs with 100,000 orders took 50.8 ms. The rule counts the middle value, 26.5 ms.

# What this does not show

- The server, which has other processors than the laptop.
- Several admins at once, or a load of orders beside it.
- What the two indexes would cost when orders and offers are written. It was not measured, because they are not added.
- The rest of each overview. Only these two statements were measured.

# Conclusion

**No index is added.** With two full days of orders both statements stay under 50 ms, and an admin does not notice that. The time grows with the number of old orders, so it has to be looked at again.

**When to change it:** with about 200,000 orders (calculated from the growth, not measured), or when an overview is opened all the time by a screen. Then these two indexes solve it:

```sql
CREATE INDEX ON orders (id) WHERE status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP');
CREATE INDEX ON offers (created_at) WHERE paired_with IS NOT NULL;
```

# History

- 2026-12-25: measured.
