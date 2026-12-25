---
id: ADR-0014
title: Find the nearest rider with a square and an exact distance
type: adr
status: approved
visibility: public
summary: Why the rider search uses plain numbers, a square and a distance formula in one query, and not hexagons (H3), PostGIS or Redis GEO.
code: [src/main/java/com/indiaai/tomato/riders/PostgresLocationStore.java, scripts/benchmarks/nearest-rider.sh, scripts/benchmarks/hexagon-distance.py]
tests: [src/test/java/com/indiaai/tomato/riders/NearestRiderTests.java]
related: [ADR-0002, ADR-0006, ADR-0011, BENCH-0001, BENCH-0002, DOM-0003, SPEC-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Context

When an order is READY, the nearest rider who is online and has a free place must be found (SPEC-0004). Every rider sends a new position every 5 seconds. So positions are written far more often than they are searched: in one city with 2,500 riders about 500 pings, but only 2 to 3 orders, per second.

Every method for this has two steps. First **collect candidates** cheaply, then **calculate the exact distance** for those that are left. Methods differ only in the first step. Squares, hexagons and index boxes are all ways to skip riders who are too far away. None of them decides who is nearest.

# Decision

We propose one SQL query on the table of ADR-0006:

1. Keep riders whose latitude and longitude lie in the **square** around the restaurant. Four comparisons of numbers.
2. Keep those who are online and have a free place.
3. Calculate the **exact distance** on the sphere (Haversine) for the rest and drop those outside the **circle**.
4. Take the nearest.

The search area is therefore a circle. The square only saves work: its corners lie outside the circle, and step 3 removes them. The columns have no index. The search stands behind the location store interface (ADR-0011), so the first step can be exchanged.

# Alternatives considered

| Option | What it does better | Why not chosen | Reconsider when |
|---|---|---|---|
| **H3 hexagons** (Uber) | All neighbours of a cell are equally far from centre to centre; ideal for supply and demand per area; the cell number can be an ordinary index or divide the work between servers | Still needs step 3. Needs a library or extension, a search over rings of cells, and a choice of cell size. Saves work we do not have | Several cities, tens of thousands of riders, or surge figures per area |
| **PostGIS** | Search 4 to 10 times faster on a fresh table and hardly slower with more riders; polygons, zones and routes | Every ping also changes the spatial index: none of the pings could be done in place, one ping cost about 40 % more, and the table grew. A further extension and image, for x86 only. Nothing else in the brief needs geometry | Delivery zones drawn as polygons, more than about 20 searches per second, or more than 5,000 riders online |
| **Redis GEO** | Fast writes, search built in | A second system. Free places are in PostgreSQL, so one query becomes two steps on data that can disagree. ADR-0002 rules it out for one server | See ADR-0002 |
| **Google S2 cells, geohash** | Like H3 with four-sided cells; one ordinary index finds them | The same reasons as H3 | The same |
| **Index on latitude and longitude** | No extension | The same price as PostGIS for every ping, for less gain | Searches outnumber pings |
| **Positions in the memory of the application** | Probably the fastest of all, not measured | Free places are in PostgreSQL, so choosing and locking a rider would be two steps. Empty after every restart. The whole comparison: ADR-0002 | See ADR-0002 |
| **Only the distance, no square** | One step less | The formula is calculated for every rider | No reason expected |

## "Are hexagons not exact?"

No. What is exact in a hexagon grid is that the **centres** of all six neighbours are about equally far away; a square has nearer and farther neighbours. That helps to compare areas, which is why Uber measures supply and demand for its prices in hexagons. A person stands anywhere in a cell. With cells of 531 m edge, two people one step apart were really between 39 m and 1.9 km apart, and choosing by steps missed the nearest rider in 83.5 % of searches (BENCH-0002). The usual use of H3 therefore ends with the same distance calculation as ours. That our square is less even than a hexagon does not matter, because it never decides anything.

## "Why not PostGIS, if its search is faster?"

Because speed does not decide here. Both answers come in under 2 ms, and the target is an offer within 1 second (BENCH-0001). `ST_DWithin` in PostGIS also starts with a box and then calculates the distance, so the method is the same; what PostGIS adds is the index. That index pays off when searches are frequent and positions change rarely. We have the opposite. Counting pings and searches together, both options need about the same work per second at our size, and plain numbers need no extension.

# Consequences

- One query answers "nearest, online, with a free place" from one database, so there is nothing to keep in step.
- Anyone can read and check the query. The tests use the same official PostgreSQL image as production.
- **Price:** every search reads all rows, so it grows with the fleet: 0.5 ms for 1,000 riders, 1.5 ms for 5,000.
- "Nearest" is a straight line, not a road. A river can make the nearest rider the slower one. H3 and PostGIS have the same limit; only a road network solves it.
- The square fails near the poles and at the 180th meridian. No city we serve is there.

# Enforcement and verification

- Measured in BENCH-0001 and BENCH-0002.
- The nearest of several riders is found with the right distance; a rider in a corner of the square but outside the circle is not; the square cuts nothing off the circle (`NearestRiderTests`).
- The whole dispatch under load: BENCH-0004.

# Open questions

None.

# History

- 2026-12-24: proposed, after both benchmarks. An earlier reason against PostGIS, no image for PostgreSQL 19, no longer holds: one exists.
- 2026-12-24: approved by the owner.
- 2026-12-24: the search now also checks for a free place, leaves riders out and locks the one it returns (SPEC-0004). The method is unchanged.
- 2026-12-25: the reason against the memory of the application corrected: the free places are the main point, not the restart. The decision is unchanged.
