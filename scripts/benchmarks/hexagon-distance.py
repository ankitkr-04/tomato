#!/usr/bin/env python3
"""Checks whether counting hexagon steps (H3) can replace a real distance when looking for the nearest rider.

Needs the library of H3:  python3 -m venv /tmp/h3 && /tmp/h3/bin/pip install h3==4.5.1
Run:                      /tmp/h3/bin/python scripts/benchmarks/hexagon-distance.py
Results: docs/benchmarks/BENCH-0002-hexagon-steps-as-distance.md
"""
import math
import random

import h3

CENTRE = (12.9716, 77.5946)
KM_PER_DEGREE = 111.195
PAIRS = 60_000
SEARCHES = 400
RIDERS = 500


def metres(a, b):
    return h3.great_circle_distance(a, b, unit="m")


def random_place(radius_km):
    distance = radius_km * math.sqrt(random.random())
    angle = random.random() * 2 * math.pi
    return (
        CENTRE[0] + distance * math.cos(angle) / KM_PER_DEGREE,
        CENTRE[1] + distance * math.sin(angle) / (KM_PER_DEGREE * math.cos(math.radians(CENTRE[0]))),
    )


def steps(a, b, resolution):
    return h3.grid_distance(h3.latlng_to_cell(*a, resolution), h3.latlng_to_cell(*b, resolution))


def real_distances_by_steps(resolution):
    ranges = {}
    for _ in range(PAIRS):
        a, b = random_place(4), random_place(4)
        count, real = steps(a, b, resolution), metres(a, b)
        low, high = ranges.get(count, (math.inf, 0))
        ranges[count] = (min(low, real), max(high, real))
    return ranges


def nearest_by_steps_compared_with_real_nearest(resolution):
    """The hexagon choice takes the first of several riders with the same number of steps."""
    detours = []
    for _ in range(SEARCHES):
        restaurant = random_place(3)
        riders = [random_place(5) for _ in range(RIDERS)]
        by_steps = min(riders, key=lambda rider: steps(restaurant, rider, resolution))
        nearest = min(riders, key=lambda rider: metres(restaurant, rider))
        if by_steps != nearest:
            detours.append(metres(restaurant, by_steps) - metres(restaurant, nearest))
    return detours


random.seed(1)
for resolution in (7, 8, 9):
    print(f"resolution {resolution}, edge {h3.average_hexagon_edge_length(resolution, unit='m'):.0f} m")
    ranges = real_distances_by_steps(resolution)
    for count in range(4):
        print(f"  {count} steps apart: really {ranges[count][0]:.0f} to {ranges[count][1]:.0f} m")
    detours = nearest_by_steps_compared_with_real_nearest(resolution)
    print(f"  not the nearest rider: {100 * len(detours) / SEARCHES:.1f} % of searches, "
          f"{sum(detours) / len(detours):.0f} m farther on average")
