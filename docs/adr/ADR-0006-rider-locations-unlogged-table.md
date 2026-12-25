---
id: ADR-0006
title: Latest rider locations in an unlogged table
type: adr
status: approved
visibility: public
summary: Keep one latest position per rider in an unlogged table separate from the rider row; decide freshness when reading.
code: [src/main/resources/db/migration/V4__rider_locations.sql, src/main/java/com/indiaai/tomato/riders/PostgresLocationStore.java]
tests: [src/test/java/com/indiaai/tomato/riders]
related: [ADR-0011, ADR-0002, ADR-0014, BENCH-0001, BENCH-0003, DOM-0003, SPEC-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Context

Each rider sends a ping every 5 seconds. Only the latest position matters for dispatch and tracking. Riders silent for 60 seconds are offline.

# Decision

We propose an `UNLOGGED` table with one row per rider, updated in place, separate from the rider's capacity row so that pings never wait for dispatch locks. A rider is online if the last ping is at most 60 seconds old, judged by database time when read. A ping may carry the time of the phone; it only decides which of two pings is newer, never who is online. One SQL query combines distance, freshness and free capacity (ADR-0014). The coordinates have no index and the table keeps free space in its pages (`fillfactor`), so a ping changes only its own row.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Redis GEO | Fast writes | A second store that does not know the free places, and it has no expiry for a single rider (ADR-0002) |
| Memory of the application | No write to a database at all | Empty after every new version, and it does not know the free places either (ADR-0002) |
| PostGIS | Real spatial index, faster search | Every ping would also change that index. ADR-0014 has the comparison, also with hexagons |
| Position columns on the rider row | One table | Pings would contend with capacity updates |
| Scheduled job that marks riders offline | Explicit status | Always slightly wrong between runs |

# Consequences

- Position writes skip the write-ahead log and are cheap.
- A database crash empties the table. Until riders ping again, within about 5 seconds, no rider is eligible.
- Location history is not kept. Any history needed for ETA or audit must be recorded separately.

# Enforcement and verification

- A rider whose last ping is 61 seconds old is not found by the search (`NearestRiderTests`). Planned with dispatch: such a rider is never offered an order.
- An older ping arriving late does not replace a newer one, also when both are the first of a rider and arrive together (`RiderPingTests`).
- A ping does not wait while dispatch holds the lock on the rider (`RiderPingTests`).
- Measured: with these settings every ping left all indexes untouched and the table did not grow (BENCH-0001). Through the whole application, 500 pings a second on a laptop: 95 of 100 under 6 ms (BENCH-0003).

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: question of the clock answered by the owner. Reasons against PostGIS corrected after measuring it. Not approved yet.
- 2026-12-24: approved by the owner.
- 2026-12-25: the memory of the application added to the alternatives. The decision is unchanged.
