---
id: BENCH-0001
title: Nearest rider search with plain numbers and with PostGIS
type: benchmark
status: approved
visibility: public
summary: PostGIS finds the nearest rider 4 to 10 times faster, plain numbers make pings cheaper and the table never grows. At our load both are far within the target, so speed does not decide.
code: [scripts/benchmarks/nearest-rider.sh]
tests: []
related: [ADR-0006, ADR-0014, SPEC-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Question

Is a square plus an exact distance, without a spatial index, fast enough to find the nearest rider, and what would PostGIS change?

# Expectation

Under 1 ms for a few thousand riders with plain numbers, taken from research, not from a measurement. PostGIS: faster search, more expensive pings, because every ping changes its index.

# Decides

- Plain numbers stay if a search is far below the target of 1 second from READY to the first offer, and pings are not slower than with PostGIS.
- PostGIS is taken if the search with plain numbers needs more than about 50 ms, or if the total work per second is clearly higher.

# Setup

| | |
|---|---|
| Machine | Laptop, Intel i3-8130U, 2 cores and 4 threads, 7.7 GB memory |
| Software | Image `postgis/postgis:19-3.7` with its default settings, for both options |
| Data | 1,000, 2,500 and 5,000 riders spread evenly over 26 × 26 km, all online, every tenth without a free place |
| Tables | Both unlogged with `fillfactor` 50. Plain: `lat`, `lng`, no index on them. PostGIS: `geography(Point)` with a GiST index |
| Search | Radius 5 km around a random place, joined with the free places, nearest first, one result. PostGIS: `ST_DWithin` and `<->` |
| Ping | One rider gets a random new position |
| Load | One connection, prepared statements, 3 seconds per step, three runs |
| Repeat with | `scripts/benchmarks/nearest-rider.sh 2500 3` (riders, seconds per step) |

# Results

2026-12-24. Middle of three runs, range in brackets, milliseconds.

| Riders | | Search on a fresh table | One ping | Search after the pings |
|---|---|---|---|---|
| 1,000 | plain | 0.54 (0.53–0.60) | 0.050 (0.049–0.052) | 0.55 (0.53–0.61) |
| | PostGIS | 0.11 (0.11–0.12) | 0.074 (0.069–0.076) | 0.39 (0.38–0.39) |
| 2,500 | plain | 0.91 (0.87–0.96) | 0.052 (0.051–0.057) | 0.99 (0.97–1.09) |
| | PostGIS | 0.16 (0.15–0.16) | 0.082 (0.070–0.083) | 0.33 (0.29–0.35) |
| 5,000 | plain | 1.48 (1.45–1.52) | 0.050 (0.050–0.052) | 1.60 (1.55–1.76) |
| | PostGIS | 0.15 (0.14–0.15) | 0.072 (0.069–0.074) | 0.33 (0.32–0.35) |

| After 3 seconds of pings without a pause | plain | PostGIS |
|---|---|---|
| Pings that left all indexes untouched | 100 % | 0 % |
| Size with indexes, 1,000 riders | 200 kB, unchanged | 328 kB to about 4 MB |
| Size with indexes, 5,000 riders | 768 kB, unchanged | 1.3 MB to about 4.8 MB |

## Work per second

Calculated from the table, for 2,500 riders who send 500 pings a second:

- plain: 26 ms for the pings, plus 0.99 ms per search;
- PostGIS: 41 ms for the pings, plus 0.33 ms per search.

They are equal at about 23 searches per second. A peak hour of 50,000 orders a day has 2 to 3 orders per second. So with a few attempts per order the totals are close, with plain numbers slightly ahead.

## The query of the application

2026-12-24, the query and table as they were built with SPEC-0003, on the image `postgres:19`: 0.34, 0.62 and 1.00 ms for 1,000, 2,500 and 5,000 riders (middle of three runs). It did not look at free places yet, so it is not comparable with the table above. The plan is one pass over all rows, as intended.

The same day with dispatch (SPEC-0004): only riders with a free place, five riders excluded, and the chosen rider locked. **0.7 to 0.9, 1.2 and 1.9 to 2.3 ms** for 1,000, 2,500 and 5,000 riders (lowest and highest of six runs). Half of the riders had no free place.

# What failed or surprised us

- **The expectation was too optimistic.** At 5,000 riders the plain search takes 1.5 ms, not under 1 ms.
- **PostGIS finds the nearest rider clearly faster**, 4 to 10 times on a fresh table and still 1.4 to 5 times after many pings. "Plain is faster" would be a wrong argument.
- **The distance formula costs almost nothing.** Without any distance the same query took 1.29 ms instead of 1.39 ms (one extra run with 5,000 riders). Reading every row is what takes the time, so a simpler formula would not help.
- A search that hardly depends on the number of riders is the strength of an index. The plain search grows with the fleet.
- **The first check of the application's query found no riders at all.** The radius was pasted as `5000`, and PostgreSQL divides two whole numbers without decimals: the square became 0 wide. The application always sends a decimal number, so it was never affected. The query now contains `6371000.0`, which is safe either way.
- Script: a second start while the first was still running failed, because both use the same container name. One of the planned runs was lost that way; the earlier complete one counts instead.

# What this does not show

- The laptop is not the server, and one connection shows no waiting between searches and pings.
- Real riders gather in busy areas and do not jump to random places. Pings came without a pause, hundreds of times faster than the 20 a second we expect in the test, so the growth of the PostGIS table is exaggerated.
- A radius of 10 km and Redis were not measured. A real dispatch is in BENCH-0004.

# Conclusion

Both are hundreds of times faster than the target of 1 second, so **speed does not decide**. Plain numbers stay, for the reasons in ADR-0014. Measure again when more than 5,000 riders are online at once, when there are more than about 20 searches per second, or when a search takes more than 50 ms.

# History

- 2026-12-24: measured.
- 2026-12-24: the query of the application added, later again with free places and the lock.
- 2026-12-24: approved by the owner.
