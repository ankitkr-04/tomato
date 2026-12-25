---
id: TEST-0003
title: Does a whole busy evening work, seen from outside?
type: test
status: approved
visibility: public
summary: A simulator plays 200 orders with 100 moving riders through the public API and fails when an order gets two riders, a rider too many orders, or a customer a wrong live view.
code: [simulator.py]
tests: []
related: [SPEC-0002, SPEC-0003, SPEC-0004, SPEC-0005, SPEC-0006, SPEC-0008, SPEC-0009, SPEC-0010, DOM-0003, BENCH-0004, BENCH-0008, TEST-0001]
supersedes: []
superseded_by: []
---

# What must be true

1. Every order is delivered, by exactly one rider, and the server names the same rider.
2. No rider ever has more orders than places. Open offers count, because they hold a place.
3. A request that arrives twice at the same moment works once: placing an order, paying it, accepting an offer.
4. The customer sees every status in the right order, sees the rider move, and the live view ends by itself after the delivery.
5. The arrival time is sensible.

# How it is tested

```sh
./simulator.py
./simulator.py https://the-server.example
SIM_ORDERS=300 SIM_SECONDS=120 ./simulator.py
```

It needs Python 3 and nothing else, and `TOMATO_EVAL_ENABLED=true` on the server. Without an address it uses `http://localhost:8080`. It exits with 1 when a rule was broken, and names it.

| What it plays | Why like this |
|---|---|
| Orders come in waves of 10 at the same moment | Evenly spread orders hide races |
| Orders, payments and accepts are sent **twice at the same moment** | A phone with a bad connection does that. The expected answers are 201 and 200, 200 and 409, 200 and 200 |
| 10 of the 100 riders never answer, the others ignore 5 of 100 offers | Only then do offers run out after 30 seconds and move on to the next rider |
| Riders ride in a straight line to the pickup and then to the customer, and send their position every 5 seconds | The nearest rider and the arrival time depend on real movement, not on random points |
| A rider who has several orders of one restaurant takes them all, and brings the nearest one first. After a delivery with more to do, the rider needs 2 minutes at the door | The arrival time assumes the same (SPEC-0010) |
| Riders are 30 times as fast as in real life. Pings, offers and the 30 seconds keep their real time | A ride of 15 minutes would otherwise make the run an hour long |
| Each customer keeps a live view open until the server ends it | The view is compared with what the rider really did |
| Everything is checked from outside | So it also works against a server whose database cannot be reached. The rules inside the database are checked by the load test ([BENCH-0004](../benchmarks/BENCH-0004-dispatch-under-load.md)) |

**Settings** are read from `.env` or from the shell, which wins (all are listed in `.env.example`): `SIM_ORDERS=200`, `SIM_SECONDS=60`, `SIM_WAVE=10`, `SIM_RIDERS=100`, `SIM_CAPACITY=2`, `SIM_SILENT_RIDERS=10`, `SIM_IGNORED_OFFERS=0.05`, `SIM_RESTAURANTS=20`, `SIM_CUSTOMERS=50`, `SIM_SPEED=30`, `SIM_LAT` and `SIM_LNG` (Bengaluru), `SIM_SEED=1`, `SIM_GIVE_UP_AFTER=300` seconds. The seed fixes the places and the choices of the riders, but not the order in which the threads run.

**One simplification:** the arrival time is compared only from the pickup on, because before that it depends on how long riders take to answer.

# Did the tests find mistakes?

Not in the application. To see whether the simulator notices any, it was given three faults: a rider with one place too few, an order that a second rider also claims, and a wrong key for the payments. It failed each time and named the reason.

It showed one gap in the API: an accepted order named the restaurant but not its position, which a real rider needs. The order has had `restaurant_location` since then, and the riders of the simulator read it after they accept.

# Results

25 December 2026, on a laptop with 2 cores that ran the server and the simulator together. All runs of this table went through the three containers of the server ([BENCH-0009](../benchmarks/BENCH-0009-memory-of-the-whole-system.md)):

| | 300 orders in 120 seconds, the load of the organisers | 600 orders, 200 riders | 1,200 orders, 400 riders |
|---|---|---|---|
| Delivered | **300 of 300** | **600 of 600** | **1,200 of 1,200** |
| Rules broken | **0** | **0** | **0** |
| Ready until accepted: median, 95 of 100 under, longest | 0.9 s, 31.2 s, 61.6 s | 0.8 s, 30.9 s, 61.4 s | 0.9 s, 31.0 s, 61.3 s |
| Arrival time wrong by, in seconds of real life: median, 95 of 100 under, longest | 9.6, 24.9, 33.0 | 9.6, 26.1, 40.8 | 10.6, 36.3, 100.2 |
| Rides with several orders of one restaurant | 13 | 52 | 166 |
| Positions sent, live events received | 5,080 and 3,769 | 10,735 and 7,665 | 19,453 and 15,120 |

The default of 200 orders in 60 seconds was played before riders could bring two orders on one ride: 200 of 200 delivered, no rule broken.

After the first runs the database was asked as well: no order accepted twice or offered to two riders at the same moment, no accept after the end of an offer, no rider with a wrong number of orders.

**On the public server** (2 processors, 4 GB; the simulator ran on a laptop with a phone connection), 300 orders in 120 seconds: **300 of 300 delivered, no rule broken.** Ready until accepted: median 1.8 s, 95 of 100 under 35.0 s, longest 122.3 s. Arrival time wrong by 9.0 s in the median, 95 of 100 under 24.7 s. 4,634 positions sent, 3,762 live events received. The database was asked afterwards as well: all seven rules held.

**With rate limits** (SPEC-0009), the hardest fair case: 300 orders in 60 seconds, all from **one** customer and **one** restaurant (`SIM_ORDERS=300 SIM_CUSTOMERS=1 SIM_RESTAURANTS=1 ./simulator.py`). 300 of 300 delivered, no rule broken, **no request refused**; ready until accepted: median 1.2 s, longest 60.9 s. Then a client that sends without any pause: in 10 seconds 3,593 requests passed, where 3,600 are allowed, and 6,574 were refused. A second user beside it got all of 171 answers, half of them within 4.8 ms.

**Why some orders wait long:** the slowest ones were offered to riders who never answer. Each of those costs the full 30 seconds that the brief demands.

# What is not tested

- **The way back to normal after a failure,** such as a restart of the server in the middle.
- **Cancelled orders and failed deliveries.** The automatic tests cover them.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Python, standard library only | k6, as in the load tests | Measures response times precisely | Cannot read server-sent events without an extension, and has to be installed | Never for this purpose; k6 stays for load |
| | Java | The language of the project | The JDK reads no JSON, so a build with a library would be needed for a script that should simply start | The simulator becomes a part of the build |
| | Node.js | Built-in requests and streams | Equal. Two other scripts of the project are already in Python | No reason expected |
| One thread for each rider, order and live view | Asynchronous code | Thousands at once | Harder to read, and 500 threads are enough here | More than about 1,000 riders |
| A file in the root of the repository | A link in the root to a file in `scripts` | Keeps all scripts together | The brief asks for a simulator, so it should be seen at once. Links in Git are a line of text on GitHub and break on Windows | No reason expected |

# History

- 2026-12-25: written with the first runs.
- 2026-12-25: riders bring several orders on one ride and go to the real restaurant. Results replaced by runs with it, up to four times the load.
- 2026-12-25: approved by the owner.
