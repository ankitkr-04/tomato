#!/usr/bin/env python3
"""The clients of memory.sh with VIEWS: more and more open live views, and the memory that each step needs.

Usage: live-views.py PROJECT VIEWS..., such as 300 600 1000 2000, with BASE_URL and DATABASE as for tracking.py.
The views of a step stay open for the next one. 100 riders send their position all the time.
"""
import asyncio
import subprocess
import sys
import time

from tracking import CUSTOMERS, Watcher, create_orders, create_people, ride, show

HOLD_SECONDS = 20


def docker(*command):
    return subprocess.run(["docker", *command], check=True, capture_output=True, text=True).stdout


def own_memory_mb(container):
    """Without the files that the system could drop at any time."""
    rows = (line.split() for line in docker("exec", container, "cat", "/sys/fs/cgroup/memory.stat").splitlines())
    return sum(int(value) for name, value in rows if name in ("anon", "shmem", "kernel")) / 2**20


def heap_in_use_mb(app):
    """After a collection, so only what is really needed. memory.sh puts a JDK into the container for this."""
    docker("exec", app, "/jdk/bin/jcmd", "1", "GC.run")
    lines = docker("exec", app, "/jdk/bin/jcmd", "1", "GC.heap_info").splitlines()
    return sum(int(line.split(" used ")[1].split("K")[0]) for line in lines
               if " used " in line and "etaspace" not in line and "class space" not in line) / 1024


async def main(project, steps):
    app, postgres, caddy = (f"{project}-{service}-1" for service in ("app", "postgres", "caddy"))
    people = await asyncio.to_thread(create_people)
    orders = await asyncio.to_thread(create_orders, people, steps[-1])
    watcher, failures, views = Watcher(), [], []
    riding = [asyncio.create_task(ride(rider, time.time() + 3600, failures)) for rider in people["riders"]]
    print("views   application   heap in use   Caddy   PostgreSQL   events after a ping")
    for wanted in [0, *steps]:
        while len(views) < wanted:
            n = len(views)
            views.append(asyncio.create_task(watcher.watch(orders[n], people["customers"][n % CUSTOMERS]["token"])))
            # A step within a few seconds, not in one moment: that is what BENCH-0006 measures.
            await asyncio.sleep(.005)
        await asyncio.sleep(HOLD_SECONDS)
        # The highest value of the step is the one before the collection.
        measured = [await asyncio.to_thread(own_memory_mb, container) for container in (app, caddy, postgres)]
        heap = await asyncio.to_thread(heap_in_use_mb, app)
        print(f"{watcher.first:5}   {measured[0]:8.0f} MB   {heap:8.0f} MB   {measured[1]:2.0f} MB   {measured[2]:7.0f} MB", end="")
        if watcher.positions:
            show("", watcher.positions)
        else:
            print()
        watcher.positions.clear()
        broken = [view for view in views if view.done()]
        if watcher.first != wanted or broken or failures:
            sys.exit(f"wanted {wanted} views, {len(broken)} of them ended, {len(failures)} positions refused")
    for task in riding + views:
        task.cancel()
    await asyncio.gather(*riding, *views, return_exceptions=True)


if __name__ == "__main__":
    asyncio.run(main(sys.argv[1], [int(step) for step in sys.argv[2:]]))
