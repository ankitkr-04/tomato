---
id: BENCH-0002
title: Can hexagon steps replace a real distance?
type: benchmark
status: approved
visibility: public
summary: No. With H3 cells of 531 m edge, counting steps picked a rider who was not the nearest in 83.5 % of searches. A hexagon grid still needs the exact distance at the end.
code: [scripts/benchmarks/hexagon-distance.py]
tests: []
related: [ADR-0014, SPEC-0004]
supersedes: []
superseded_by: []
---

# Question

Hexagon grids are often described as exact for distances. Can we choose the nearest rider by counting hexagons, without calculating a distance?

# Expectation

No. A cell stands for an area, so two riders in the same cell look equally far away. How large the mistake is was not known.

# Decides

If counting steps found the nearest rider almost always, a hexagon column with an ordinary index could replace the distance calculation.

# Setup

| | |
|---|---|
| Software | H3 4.5.1, the library published by Uber, called from Python |
| Data | Random places around the centre of Bengaluru |
| Real distance per number of steps | 60,000 random pairs, up to 8 km apart |
| Choice of a rider | 400 searches, each among 500 riders within 5 km. Several riders with the same number of steps: the first one is taken |
| Repeat with | `scripts/benchmarks/hexagon-distance.py`; the start of the file says how to install H3. The random numbers are fixed, so the result is always the same |

# Results

2026-12-24. Run twice with the same numbers.

| Cell size (resolution) | Same cell | 1 step | 2 steps | Not the nearest rider | Extra way on average, when wrong |
|---|---|---|---|---|---|
| Edge 1,406 m (7) | 26 to 2,598 m | 75 to 5,053 m | 1,764 to 7,214 m | 98.0 % | 1,021 m |
| Edge 531 m (8) | 13 to 1,000 m | 39 to 1,913 m | 622 to 2,856 m | 83.5 % | 315 m |
| Edge 201 m (9) | 13 to 363 m | 45 to 696 m | 274 to 1,074 m | 55.0 % | 144 m |

# What failed or surprised us

- One step can mean 39 m or 1.9 km at resolution 8. The ranges overlap: a rider two steps away can be nearer than one who is one step away.
- Even small cells fail in more than half of the searches.

# What this does not show

Speed. And it is no argument against hexagons as such: used to collect candidates, followed by the exact distance, they give the right rider.

# Conclusion

As expected, a step count is not a distance. What is equal in a hexagon grid is the distance between the **centres** of neighbouring cells, not between the people in them. With hexagons we would still need the same last step as now: calculate the distance and take the smallest.

# History

- 2026-12-24: measured.
- 2026-12-24: approved by the owner.
