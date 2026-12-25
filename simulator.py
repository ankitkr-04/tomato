#!/usr/bin/env python3
"""Plays a busy evening through the public API: 200 orders, 100 moving riders, and customers who watch.

Usage: ./simulator.py [BASE_URL], by default http://localhost:8080. Also works against a server.
It needs TOMATO_EVAL_ENABLED=true there, and only Python here. Exits with 1 if a rule was broken.
Every value below can be changed in .env or for one run: SIM_ORDERS=300 SIM_SECONDS=120 ./simulator.py
What it checks and why: docs/testing/TEST-0003-simulator.md
"""
import collections
import hashlib
import hmac
import http.client
import json
import math
import os
import pathlib
import random
import sys
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import urlparse


def read_env_file():
    file = pathlib.Path(__file__).with_name(".env")
    lines = file.read_text().splitlines() if file.exists() else []
    return dict(line.split("=", 1) for line in lines if line.startswith(("SIM_", "TOMATO_PAYMENT_")))


# A variable of the shell wins over the file.
ENVIRONMENT = read_env_file() | os.environ


def setting(name, default):
    return type(default)(ENVIRONMENT.get(f"SIM_{name}", default))


ORDERS = setting("ORDERS", 200)
RIDERS = setting("RIDERS", 100)
CAPACITY = setting("CAPACITY", 2)
RESTAURANTS = setting("RESTAURANTS", 20)
CUSTOMERS = setting("CUSTOMERS", 50)
# All orders are placed within this time, in waves: orders at the same moment show races, evenly spread ones hide them.
SECONDS = setting("SECONDS", 60)
WAVE = setting("WAVE", 10)
# These riders are online and never answer. The others ignore a share of their offers.
SILENT_RIDERS = setting("SILENT_RIDERS", 10)
IGNORED_OFFERS = setting("IGNORED_OFFERS", 0.05)
# Riders ride this much faster than in real life. Pings, offers and the 30 seconds keep their real time.
SPEED = setting("SPEED", 30.0)
LAT, LNG = setting("LAT", 12.9716), setting("LNG", 77.5946)
SEED = setting("SEED", 1)
# Orders that are not delivered by then count as lost.
GIVE_UP_AFTER = setting("GIVE_UP_AFTER", 300)
# The value of the brief, not a secret.
WEBHOOK_SECRET = ENVIRONMENT.get("TOMATO_PAYMENT_WEBHOOK_SECRET", "whsec_aiopen_r2_test")

BASE = urlparse(sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080")
TOTAL = 250
PING_EVERY = 5
LOOK_EVERY = 1
SPREAD_KM = 2
# Like tomato.tracking, so that the arrival time of the server can be compared with the real one.
ROAD_FACTOR, SPEED_KMH, STOP_SECONDS = 1.4, 20, 120
KM_PER_SECOND = SPEED_KMH / ROAD_FACTOR / 3600 * SPEED
KM_PER_DEGREE = 111.2
PATH = ["PLACED", "ACCEPTED", "READY", "PICKED_UP", "DELIVERED"]


class Results:
    """What all threads report."""

    def __init__(self):
        self.lock = threading.Lock()
        self.counts = collections.Counter()
        self.broken = []
        self.seconds = collections.defaultdict(list)

    def count(self, what):
        with self.lock:
            self.counts[what] += 1

    def took(self, what, seconds):
        with self.lock:
            self.seconds[what].append(seconds)

    def rule(self, holds, what):
        if not holds:
            with self.lock:
                self.broken.append(what)


class Order:
    def __init__(self, order_id, customer, restaurant, place):
        self.id, self.customer, self.restaurant, self.place = order_id, customer, restaurant, place
        self.pickup = None
        self.ready_at = self.picked_up_at = self.left_at = self.delivered_at = None
        self.promised_seconds = None
        self.riders = set()


results = Results()
orders = {}
stop = threading.Event()


class Client:
    """One user with one connection, as an app has it."""

    def __init__(self, token=None):
        self.token, self.connection, self.last_used = token, None, 0

    def call(self, method, path, body=None, headers=None):
        # The server closes a connection that is silent for 20 seconds.
        if self.connection is None or time.monotonic() - self.last_used > 10:
            self.close()
            self.connection = connect(30)
        data = body if isinstance(body, str) or body is None else json.dumps(body)
        self.connection.request(method, "/api" + path, data, self.headers() | (headers or {}))
        answer = self.connection.getresponse()
        text = answer.read()
        self.last_used = time.monotonic()
        return answer.status, json.loads(text or "{}")

    def headers(self):
        known = {"Content-Type": "application/json"}
        return known | {"Authorization": f"Bearer {self.token}"} if self.token else known

    def close(self):
        if self.connection:
            self.connection.close()


def connect(timeout):
    kind = http.client.HTTPSConnection if BASE.scheme == "https" else http.client.HTTPConnection
    return kind(BASE.netloc, timeout=timeout)


def twice(token, method, path, body=None, headers=None):
    """The same request two times at the same moment, as a phone with a bad connection sends it."""
    start = threading.Barrier(2)

    def send():
        client = Client(token)
        start.wait()
        try:
            return client.call(method, path, body, headers)
        finally:
            client.close()

    with ThreadPoolExecutor(2) as pool:
        return [one.result() for one in [pool.submit(send), pool.submit(send)]]


def near_centre(chance):
    distance, angle = SPREAD_KM * math.sqrt(chance.random()), chance.uniform(0, 2 * math.pi)
    return (LAT + distance * math.cos(angle) / KM_PER_DEGREE,
            LNG + distance * math.sin(angle) / KM_PER_DEGREE / math.cos(math.radians(LAT)))


def kilometres(position, target):
    north = (target[0] - position[0]) * KM_PER_DEGREE
    east = (target[1] - position[1]) * KM_PER_DEGREE * math.cos(math.radians(LAT))
    return math.hypot(north, east)


def step(position, target, km):
    """The next position on the straight line, and whether the target is reached."""
    left = kilometres(position, target)
    if left <= km:
        return target, True
    share = km / left
    return tuple(a + (b - a) * share for a, b in zip(position, target)), False


class Rider:
    def __init__(self, number, actor):
        self.id, self.client = actor["id"], Client(actor["token"])
        self.chance = random.Random(f"{SEED}-rider-{number}")
        self.silent = number < SILENT_RIDERS
        self.position = near_centre(self.chance)
        self.next_ping = 0
        self.ignored = set()
        self.jobs = []
        self.at_the_door_until = 0
        self.ridden_km = 0

    def work(self):
        time.sleep(self.chance.random() * LOOK_EVERY)
        last = time.monotonic()
        while not stop.is_set():
            if time.monotonic() >= self.next_ping:
                self.ping()
            self.answer_offers()
            now = time.monotonic()
            self.ride((now - last) * KM_PER_SECOND)
            last = now
            stop.wait(LOOK_EVERY)
        self.client.close()
        results.took("kilometres of a rider", self.ridden_km * ROAD_FACTOR)

    def ping(self):
        status, _ = self.client.call(
            "POST", f"/riders/{self.id}/location", {"lat": self.position[0], "lng": self.position[1]})
        results.rule(status == 200, f"a ping got {status}")
        results.count("pings")
        self.next_ping = time.monotonic() + PING_EVERY

    def answer_offers(self):
        status, answer = self.client.call("GET", f"/riders/{self.id}/offers")
        results.rule(status == 200, f"the list of offers got {status}")
        offers = answer.get("offers", [])
        # An open offer holds a place too.
        results.rule(len(offers) + len(self.jobs) <= CAPACITY, f"rider {self.id} has more orders than places")
        for offer in offers:
            order = orders.get(offer["order_id"])
            if order is None or self.silent or offer["offer_id"] in self.ignored:
                continue
            if self.chance.random() < IGNORED_OFFERS:
                self.ignored.add(offer["offer_id"])
                results.count("offers ignored")
            else:
                self.accept(offer, order)

    def accept(self, offer, order):
        answers = twice(self.client.token, "POST", f"/riders/{self.id}/offers/{offer['offer_id']}/accept")
        states = {status for status, _ in answers}
        if states == {409}:
            # Seen in time and answered too late: the offer belongs to nobody any more.
            results.count("offers accepted too late")
            return
        results.rule(states == {200}, f"accepting twice at once got {states}")
        with results.lock:
            order.riders.add(self.id)
        results.took("ready until accepted", time.monotonic() - order.ready_at)
        status, seen = self.client.call("GET", f"/orders/{order.id}")
        results.rule(status == 200, f"a rider who accepted got {status} for the order")
        order.pickup = seen["restaurant_location"]["lat"], seen["restaurant_location"]["lng"]
        results.count("accepted")
        self.jobs.append(order)

    def ride(self, km):
        """What is on the bike first, the nearest customer next. Then all that waits at one restaurant."""
        if not self.jobs or time.monotonic() < self.at_the_door_until:
            return
        on_the_bike = [order for order in self.jobs if order.picked_up_at]
        # The IDs grow with time.
        oldest = min(self.jobs, key=lambda order: order.id)
        target = min((order.place for order in on_the_bike),
                     key=lambda place: kilometres(self.position, place), default=oldest.pickup)
        before = self.position
        self.position, arrived = step(self.position, target, km)
        self.ridden_km += kilometres(before, self.position)
        if not arrived:
            return
        # An app reports the place at which something happens.
        self.ping()
        if on_the_bike:
            self.deliver(next(order for order in on_the_bike if order.place == target))
        else:
            self.collect(oldest.restaurant)

    def deliver(self, order):
        order.delivered_at = time.monotonic()
        self.report(order, "DELIVERED")
        self.jobs.remove(order)
        results.count("delivered")
        results.took("ready until delivered", (order.delivered_at - order.ready_at) * SPEED / 60)
        if self.jobs:
            self.at_the_door_until = time.monotonic() + STOP_SECONDS / SPEED

    def collect(self, restaurant):
        together = [order for order in self.jobs if order.restaurant == restaurant]
        for order in together:
            order.picked_up_at = time.monotonic()
            self.report(order, "PICKED_UP")
        for order in together:
            order.left_at = time.monotonic()
        if len(together) > 1:
            results.count("rides with several orders")

    def report(self, order, status):
        answer, _ = self.client.call("POST", f"/orders/{order.id}/status", {"status": status})
        results.rule(answer == 200, f"{status} got {answer}")


def play_order(number, moment, customer, restaurant):
    """The customer orders and watches, the provider reports the payment, the restaurant cooks."""
    chance = random.Random(f"{SEED}-order-{number}")
    place = near_centre(chance)
    if stop.wait(max(0, moment - time.monotonic())):
        return
    body = {"restaurant_id": restaurant["id"], "total": TOTAL, "location": {"lat": place[0], "lng": place[1]}}
    answers = twice(customer["token"], "POST", "/orders", body, {"Idempotency-Key": str(uuid.uuid4())})
    results.rule(sorted(status for status, _ in answers) == [200, 201]
                 and answers[0][1]["id"] == answers[1][1]["id"],
                 f"ordering twice with one key got {[status for status, _ in answers]}")
    order = Order(answers[0][1]["id"], customer, restaurant["id"], place)
    orders[order.id] = order
    results.count("placed")
    watcher = threading.Thread(target=guarded, args=(watch, order), daemon=True)
    watcher.start()

    pay(order)
    if stop.wait(chance.uniform(2, 6)):
        return
    kitchen = Client(restaurant["token"])
    order.ready_at = time.monotonic()
    status, _ = kitchen.call("POST", f"/orders/{order.id}/status", {"status": "READY"})
    kitchen.close()
    results.rule(status == 200, f"READY got {status}")

    watcher.join()
    if order.delivered_at:
        compare(order)


def pay(order):
    event = json.dumps({"id": f"evt_{order.id}", "type": "payment.succeeded",
                        "data": {"order_id": order.id, "amount": TOTAL}})
    now = int(time.time())
    signature = hmac.new(WEBHOOK_SECRET.encode(), f"{now}.{event}".encode(), hashlib.sha256).hexdigest()
    answers = twice(None, "POST", "/payments/webhook", event, {"X-Signature": f"t={now},v1={signature}"})
    results.rule(sorted(status for status, _ in answers) == [200, 409],
                 f"paying twice with one event got {[status for status, _ in answers]}")


def watch(order):
    """The live view of the customer, until the server ends it."""
    connection = connect(40)
    connection.request("GET", f"/api/orders/{order.id}/track", headers={"Authorization": f"Bearer {order.customer['token']}"})
    stream = connection.getresponse()
    results.rule(stream.status == 200, f"the live view got {stream.status}")
    seen, positions = [], set()
    while not stop.is_set() and (line := stream.readline()):
        if not line.startswith(b"data:"):
            continue
        state = json.loads(line[5:])
        if not seen or seen[-1] != state["status"]:
            seen.append(state["status"])
        if state["rider_location"]:
            positions.add((state["rider_location"]["lat"], state["rider_location"]["lng"]))
        # Before the rider leaves, a second order may still be missing on the bike.
        if state["status"] == "PICKED_UP" and order.left_at and order.promised_seconds is None:
            order.promised_seconds = (time.monotonic(), state["eta"]["seconds"])
        results.count("live events")
    connection.close()
    if order.delivered_at:
        # The view opens a moment after the order, so the first status may be missing.
        results.rule(seen in (PATH, PATH[1:]), f"a customer saw {seen}")
        results.rule(len(positions) > 0, "a customer never saw the rider")


def compare(order):
    """What the server says at the end against what the riders did."""
    client = Client(order.customer["token"])
    _, state = client.call("GET", f"/orders/{order.id}")
    client.close()
    results.rule(len(order.riders) == 1, f"order {order.id} was accepted by {len(order.riders)} riders")
    results.rule(state["status"] == "DELIVERED" and {state["rider_id"]} == order.riders,
                 f"order {order.id} is {state['status']} with rider {state['rider_id']}")
    if order.promised_seconds:
        seen_at, seconds = order.promised_seconds
        # Back to the time of real life, in which the server thinks.
        results.took("arrival time wrong by", abs(order.delivered_at - seen_at - seconds / SPEED) * SPEED)


def guarded(work, *arguments):
    """An error in a thread must not disappear."""
    try:
        work(*arguments)
    except Exception as error:
        if not stop.is_set():
            results.rule(False, f"{getattr(work, '__name__', work)}: {type(error).__name__} {error}")


def create_people():
    status, people = Client().call("POST", "/eval/actors", {
        "riders": RIDERS, "restaurants": RESTAURANTS, "customers": CUSTOMERS,
        "near": {"lat": LAT, "lng": LNG}, "rider_capacity": CAPACITY})
    if status != 200:
        sys.exit(f"No test people, status {status}. Is TOMATO_EVAL_ENABLED=true set on the server?")
    return people


def show_progress(started):
    counts = results.counts
    waiting = counts["placed"] - counts["accepted"]
    print(f"{time.monotonic() - started:4.0f} s   placed {counts['placed']:4}   without rider {waiting:4}"
          f"   on the way {counts['accepted'] - counts['delivered']:4}   delivered {counts['delivered']:4}"
          f"   broken rules {len(results.broken)}", flush=True)


def show_times(what, unit="s"):
    values = sorted(results.seconds[what])
    if values:
        at = lambda share: values[min(len(values) - 1, int(share * len(values)))]
        print(f"{what}: median {at(.5):.1f} {unit}, 95 of 100 under {at(.95):.1f} {unit}, longest {values[-1]:.1f} {unit}")


def main():
    people = create_people()
    print(f"{ORDERS} orders within {SECONDS} s in waves of {WAVE}, {RIDERS} riders with {CAPACITY} places"
          f" ({SILENT_RIDERS} never answer), {SPEED:.0f} times real speed, seed {SEED}")
    started = time.monotonic()
    waves = max(1, math.ceil(ORDERS / WAVE))
    riding = [threading.Thread(target=guarded, args=(Rider(number, actor).work,), daemon=True)
              for number, actor in enumerate(people["riders"])]
    for thread in riding:
        thread.start()
    running = []
    for number in range(ORDERS):
        moment = started + 1 + number // WAVE * SECONDS / waves
        running.append(threading.Thread(target=guarded, daemon=True, args=(
            play_order, number, moment, people["customers"][number % CUSTOMERS],
            people["restaurants"][number % RESTAURANTS])))
        running[-1].start()
    while any(thread.is_alive() for thread in running) and time.monotonic() - started < GIVE_UP_AFTER:
        time.sleep(5)
        show_progress(started)
    stop.set()
    # The riders report their kilometres when they stop.
    for thread in riding:
        thread.join(5)

    counts = results.counts
    results.rule(counts["placed"] == ORDERS, f"only {counts['placed']} of {ORDERS} orders were placed")
    results.rule(counts["delivered"] == ORDERS, f"only {counts['delivered']} of {ORDERS} orders were delivered")
    print(f"\n{counts['pings']} pings, {counts['live events']} live events, {counts['offers ignored']} offers ignored,"
          f" {counts['offers accepted too late']} accepted too late,"
          f" {counts['rides with several orders']} rides with several orders of one restaurant")
    show_times("ready until accepted")
    show_times("ready until delivered", "min of real life")
    show_times("arrival time wrong by", "s of real life")
    print(f"all riders together: {sum(results.seconds['kilometres of a rider']):.0f} km")
    if results.broken:
        print(f"\nFAILED: {len(results.broken)} times a rule was broken")
        for what, times in collections.Counter(results.broken).most_common(15):
            print(f"  {times} x {what}")
        sys.exit(1)
    print("\nPASSED: every order was delivered once, by one rider, and no rider had more orders than places")


main()
