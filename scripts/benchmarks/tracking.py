#!/usr/bin/env python3
"""The clients of tracking.sh: many open streams, riders who send pings, and how late events arrive.

Usage: tracking.py STREAMS SECONDS, with BASE_URL, DATABASE (container) and APP_PID in the environment.
The database runs on this machine, so its times and ours come from the same clock.
"""
import asyncio
import json
import os
import random
import subprocess
import sys
import time
import urllib.request
from datetime import datetime
from urllib.parse import urlparse

RIDERS = 100
CUSTOMERS = 300
PING_EVERY = 5

BASE = urlparse(os.environ["BASE_URL"])


def sql(text):
    done = subprocess.run(
        ["docker", "exec", "-i", os.environ["DATABASE"], "psql", "-U", "tomato", "-qtA", "-v", "ON_ERROR_STOP=1"],
        input=text, capture_output=True, text=True, check=True)
    return done.stdout.split()


def create_people():
    body = json.dumps({"riders": RIDERS, "restaurants": 1, "customers": CUSTOMERS,
                       "near": {"lat": 12.9716, "lng": 77.5946}, "rider_capacity": 2}).encode()
    request = urllib.request.Request(BASE.geturl() + "/api/eval/actors", body, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request) as answer:
        return json.load(answer)


def create_orders(people, count):
    """Orders on their way. SQL walks the legal path; the free places of the riders do not matter here."""
    rows = ",".join(
        f"('{people['customers'][n % CUSTOMERS]['id']}'::uuid, '{people['riders'][n % RIDERS]['id']}'::uuid, 'run-{time.time_ns()}-{n}')"
        for n in range(count))
    return sql(f"""
        BEGIN;
        CREATE TEMP TABLE made ON COMMIT DROP AS SELECT uuidv7() AS id, * FROM (VALUES {rows}) AS v (customer, rider, key);
        INSERT INTO orders (id, customer_id, restaurant_id, total, lat, lng, idempotency_key, request)
            SELECT id, customer, '{people['restaurants'][0]['id']}', 100, 12.96, 77.60, key, '{{}}' FROM made;
        INSERT INTO order_events (order_id, to_status) SELECT id, 'PLACED' FROM made;
        UPDATE orders SET status = 'ACCEPTED' FROM made WHERE orders.id = made.id;
        INSERT INTO order_events (order_id, to_status) SELECT id, 'ACCEPTED' FROM made;
        UPDATE orders SET status = 'READY', rider_id = rider FROM made WHERE orders.id = made.id;
        INSERT INTO order_events (order_id, to_status) SELECT id, 'READY' FROM made;
        UPDATE orders SET status = 'PICKED_UP' FROM made WHERE orders.id = made.id;
        INSERT INTO order_events (order_id, to_status) SELECT id, 'PICKED_UP' FROM made;
        SELECT id FROM made ORDER BY id;
        COMMIT;""")


def deliver_all():
    """At one moment, the worst case for a refresh. Returns when it was committed."""
    sql("""
        WITH done AS (UPDATE orders SET status = 'DELIVERED' WHERE status = 'PICKED_UP' RETURNING id)
        INSERT INTO order_events (order_id, to_status) SELECT id, 'DELIVERED' FROM done;""")
    return time.time()


def heap_kb():
    subprocess.run(["jcmd", os.environ["APP_PID"], "GC.run"], check=True, capture_output=True)
    lines = subprocess.run(["jcmd", os.environ["APP_PID"], "GC.heap_info"], check=True, capture_output=True, text=True).stdout
    # One line for each generation, or one for the whole heap, depending on the collector.
    return sum(int(line.split(" used ")[1].split("K")[0]) for line in lines.splitlines()
               if " used " in line and "etaspace" not in line and "class space" not in line)


def cpu_seconds():
    with open(f"/proc/{os.environ['APP_PID']}/stat") as stat:
        fields = stat.read().rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")


class Watcher:
    def __init__(self):
        self.positions, self.delivered, self.first, self.ended = [], [], 0, 0

    async def watch(self, order, token):
        reader, writer = await asyncio.open_connection(BASE.hostname, BASE.port, limit=1 << 16)
        writer.write(f"GET /api/orders/{order}/track HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer {token}\r\n\r\n".encode())
        status = await reader.readline()
        if b" 200" not in status:
            raise SystemExit(f"refused: {status!r}")
        first = True
        event = None
        while line := await reader.readline():
            if line.startswith(b"event:"):
                event = line[6:].strip()
            elif line.startswith(b"data:"):
                now, state = time.time(), json.loads(line[5:])
                if first:
                    self.first += 1
                    first = False
                elif event == b"location":
                    self.positions.append(now - datetime.fromisoformat(state["rider_location"]["received_at"]).timestamp())
                elif state["status"] == "DELIVERED":
                    self.delivered.append(now)
            elif line == b"0\r\n":
                self.ended += 1
                break
        writer.close()


async def ride(rider, stop_at, failures):
    """One connection for each rider, as an app would keep it."""
    await asyncio.sleep(random.uniform(0, PING_EVERY))
    reader, writer = await asyncio.open_connection(BASE.hostname, BASE.port)
    lat, lng = 12.96 + random.uniform(-0.02, 0.02), 77.60 + random.uniform(-0.02, 0.02)
    while time.time() < stop_at:
        lat += random.uniform(-0.0002, 0.0002)
        body = json.dumps({"lat": lat, "lng": lng})
        writer.write(f"POST /api/riders/{rider['id']}/location HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer {rider['token']}\r\n"
                     f"Content-Type: application/json\r\nContent-Length: {len(body)}\r\n\r\n{body}".encode())
        head = await reader.readuntil(b"\r\n\r\n")
        if b" 200" not in head.split(b"\r\n")[0]:
            failures.append(head)
        await reader.readuntil(b"}")
        if b"chunked" in head.lower():
            await reader.readuntil(b"0\r\n\r\n")
        await asyncio.sleep(PING_EVERY)
    writer.close()


def show(name, values):
    values = sorted(values)
    at = lambda share: values[min(len(values) - 1, int(share * len(values)))]
    print(f"  {name}: {len(values)}, median {at(.5):.2f} s, p95 {at(.95):.2f} s, longest {values[-1]:.2f} s")


async def main(streams_wanted, seconds):
    people = create_people()
    orders = create_orders(people, streams_wanted)
    watcher, failures = Watcher(), []
    heap = heap_kb()
    streams = [asyncio.create_task(watcher.watch(order, people["customers"][n % CUSTOMERS]["token"]))
               for n, order in enumerate(orders)]
    deadline = time.time() + 30
    while watcher.first < streams_wanted and time.time() < deadline:
        await asyncio.sleep(.1)
        for task in streams:
            if task.done():
                task.result()
    print(f"{streams_wanted} streams, {RIDERS} riders, {seconds} seconds")
    print(f"  streams with a first event: {watcher.first}")
    print(f"  heap for each stream: {(await asyncio.to_thread(heap_kb) - heap) / streams_wanted:.1f} KB")
    before, started = cpu_seconds(), time.time()
    stop_at = started + seconds
    await asyncio.gather(*(ride(rider, stop_at, failures) for rider in people["riders"]))
    print(f"  processor: {(cpu_seconds() - before) / (time.time() - started) * 100:.0f} % of one core")
    show("events after a ping", watcher.positions)
    # The rest of the last pings.
    await asyncio.sleep(1.5)
    committed = await asyncio.to_thread(deliver_all)
    await asyncio.wait(streams, timeout=15)
    show("events after a delivery, all at once", [at - committed for at in watcher.delivered])
    print(f"  streams ended by the server: {watcher.ended}, refused pings: {len(failures)}")
    if failures or not (watcher.first == watcher.ended == len(watcher.delivered) == streams_wanted):
        sys.exit("Something is missing")


if __name__ == "__main__":
    asyncio.run(main(int(sys.argv[1]), int(sys.argv[2])))
