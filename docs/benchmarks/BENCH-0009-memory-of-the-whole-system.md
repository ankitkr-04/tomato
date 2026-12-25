---
id: BENCH-0009
title: How much memory the whole system needs
type: benchmark
status: approved
visibility: public
summary: Less than 1 GB for application, database and proxy, also with four times the expected load, or with 2,000 live views. Each 100 live views need 20 MB. A proxy with too little memory stops answering without any error.
code: [scripts/benchmarks/memory.sh, scripts/benchmarks/live-views.py, deploy/compose.yaml, Dockerfile, simulator.py]
tests: []
related: [ADR-0002, BENCH-0004, BENCH-0006, TEST-0003, RUN-0004]
supersedes: []
superseded_by: []
---

# Question

Is a server with 2 GB of memory enough for the application, PostgreSQL and Caddy together, or does it need 4 GB?

# Expectation

Written before the first run. A server with 2 GB has about 1,950 MB. The operating system and Docker need 300 to 450 of them, so about 1,500 remain.

- **1,540 MB** (application 900 with a heap of 512, PostgreSQL 512, Caddy 128): no rule broken, nothing killed, the application stays below 700 MB and PostgreSQL below 400.
- **1,024 MB** (640 with a heap of 320, 320, 64): works too, with a little more garbage collection.
- **1,540 MB with twice the load** (600 orders in 2 minutes, 200 riders; asked for by the owner while the first setup ran, and written down before this step): also no rule broken and nothing killed. The application needs perhaps 100 MB more for connections and live views, so it stays below 750 MB. Answers may be slower, because the laptop also plays all riders and customers.
- **688 MB** (448 with a heap of 192, 192, 48): works or fails at the edge. It shows how much room the first setup has.

**How it grows,** also asked for by the owner and written down before the run. One setup, 1,540 MB:

- **Live views: 0, 300, 600, 1,000 and 2,000 open at the same time,** 2,000 being the limit of the application. BENCH-0006 found 55 KB of heap for each view with 300 of them and 101 KB with 2,000. So the heap in use should grow from about 60 MB to 80, 110, 150 and 260 MB. Caddy keeps two connections for each view, perhaps 40 KB together: about 100 MB with 2,000, close to its limit of 128. PostgreSQL does not notice views, because one query reads for all of them.
- **Orders: 300, 600 and 1,200 in 2 minutes.** Orders are finished quickly and leave little in memory, so twice the orders should need far less than twice the memory. We expect the processor to be the limit first.

# Decides

- 1,540 MB without a killed process **also with twice the load**, and with at least a tenth of the application's limit unused then: 2 GB is enough. We cannot know the real load exactly, so the expected one alone would not be an answer.
- 1,024 MB works as well: 2 GB has room for a mistake in our calculation.
- Otherwise 4 GB.

# Setup

- [scripts/benchmarks/memory.sh](../../scripts/benchmarks/memory.sh) starts the three containers of [deploy/compose.yaml](../../deploy/compose.yaml), exactly as on the server, but without HTTPS. All requests go through Caddy.
- The load is the simulator ([TEST-0003](../testing/TEST-0003-simulator.md)): orders, payments and accepts are sent twice at the same moment, riders move, each customer keeps a live view open until the delivery.
- For the growth of live views, [live-views.py](../../scripts/benchmarks/live-views.py) opens more and more of them and keeps them open, while 100 riders send their position every 5 seconds.
- Memory is read once a second from outside the container. "Highest" is what the programs store. The program files come on top; they are named where they matter.
- A laptop with 2 cores and 7.7 GB played everything: the server, all riders and all customers. Intel, not ARM.

# Results

25 December 2026, one run for each column.

## Orders

| | Expected load | **Twice** | Four times | Expected load, small limits |
|---|---|---|---|---|
| Orders in 2 minutes, riders | 300, 100 | 600, 200 | 1,200, 400 | 300, 100 |
| Limits: application (heap), PostgreSQL, Caddy | 900 (512), 512, 128 | 900 (512), 512, 256 | 900 (512), 512, 256 | 640 (320), 320, 128 |
| Rules broken, killed, server errors | 0, 0, 0 | **0, 0, 0** | 0, 0, 0 | 0, 0, 0 |
| Application, highest | 480 MB | **502 MB** | 520 MB | 318 MB |
| PostgreSQL, highest | 82 MB | 81 MB | 85 MB | 74 MB |
| Caddy, highest | 55 MB | 87 MB | 159 MB | 53 MB |
| All three together | 617 MB | **670 MB** | 764 MB | 445 MB |
| Answers: 95 and 99 of 100 under | 27, 59 ms | 19, 38 ms | 46, 99 ms | 17, 35 ms |

With four times the load the log of Caddy was longer than the 30 MB it keeps, so the times there are those of the last part.

## Live views

| Open at the same time | Application | Of it heap in use | Caddy | PostgreSQL | An event after a ping: 95 of 100, longest |
|---|---|---|---|---|---|
| 0 | 397 MB | 29 MB | 21 MB | 55 MB | |
| 300 | 470 MB | 62 MB | 56 MB | 61 MB | 1.06 s, 1.16 s |
| 600 | 472 MB | 94 MB | 87 MB | 62 MB | 1.03 s, 1.15 s |
| 1,000 | 474 MB | 138 MB | 139 MB | 62 MB | 1.04 s, 1.14 s |
| 2,000 | 570 MB | 246 MB | 210 MB | 62 MB | 1.10 s, 1.29 s |

"Heap in use" was read right after a garbage collection, so it is what the views really need. The whole application hardly grows until 1,000, because Java first uses the garbage it had not collected yet.

**How to plan:** 100 more live views need about 11 MB in the application and 9 to 12 MB in Caddy, so **about 20 MB together**. It grows evenly. Orders cost little, because they end: twice the orders needed 53 MB more, and most of that is their live views.

## Too little memory for Caddy

| Limits | Result |
|---|---|
| 640 (320), 320, **64** | All requests timed out after 70 of 300 orders |
| 900 (512), 512, **64** | The same, after the same 70 orders. Caddy read **65 GB** from its own files, the application 96 MB |
| 448 (192), 192, **48** | The first request was refused already |

# What failed or surprised us

- **The proxy was the first to fail, not Java or the database.** Nobody had thought about it: the expectation above says only that it comes close to its limit with 2,000 views.
- **It failed without a sign.** Nothing was killed, no log had an error, the health check of the application stayed green. When the memory is full, Linux throws away what it can read again, and that includes the program itself: about 40 MB of Caddy. Then it reads the program from the disk, again and again.
- **The first measurement did not show it,** because it counted only what the programs store. The script now also counts the files in use and what was read again.
- **128 MB for Caddy passed the expected load, but left hardly any room.** With twice the orders it needed 110 MB with its program, and 1,000 live views need 139 MB without it. With only the expected load we would not have noticed.
- **Java takes what it is given.** With a heap of 320 MB the application did the same work with 318 MB instead of 480, and not slower. So the 480 MB contain a lot of garbage that was not worth collecting yet.
- **The application needs less than expected:** 502 MB with twice the load instead of up to 750.
- **1,024 MB failed and 1,088 MB passed.** The only difference is 64 MB more for Caddy.
- **The setup with 688 MB says nothing about Java or PostgreSQL,** because Caddy failed first. We did not repeat it: nobody needs such a small server.

# What was changed

- Caddy gets 320 MB instead of 128: 210 for 2,000 live views, 40 for the program, 70 as a reserve. Repeated with this limit: 1,000 and 2,000 views, no view lost, events as fast as before.
- Tried and taken out again: telling Caddy to collect its garbage earlier (`GOMEMLIMIT=160MiB`). It needed 200 MB instead of 210 with 2,000 views, which is not worth a setting.
- The other limits stay. Together the limits are 1,732 MB, more than a server with 2 GB can give at once. They are the most that each may take if something goes wrong, not what is used.

# What this does not show

- **ARM.** The proposed server has another kind of processor. Memory should be about the same, speed not.
- **The memory of the operating system and Docker.** On the laptop it cannot be told apart from everything else, and we assumed 300 to 450 MB. Ubuntu on the real server used 499 MB before anything was installed, so on 2 GB about 1,450 remain. The conclusion stays the same.
- **HTTPS.** Encryption was off. On the real server, with HTTPS and the expected load, Caddy needed 61 MB, the application 475 and PostgreSQL 83, read with `docker stats`.
- **Weeks of running.** The runs took minutes. PostgreSQL will fill its 256 MB of shared buffers in time.
- **Real AI answers.** They were off.

# Conclusion

**2 GB are enough,** also with twice the expected load: 670 MB of about 1,500 that remain beside the system. 4 GB are not needed for memory. If the real server swaps after all, change its size; the steps are in the runbook.

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| 2 GB | 4 GB | Room for anything we did not think of | Costs about four times as much and would be mostly empty | Less than 250 MB stay available on the server |
| | 1 GB | Cheaper still | The small limits worked with 445 MB, but beside the system only about 600 MB are left, and 2,000 live views alone need 400 more | Never for this purpose |
| A limit for each container | No limits | Nothing to calculate, and Caddy could not have failed this way | One container with a leak would take the memory of the database | No reason expected |

# Repeat it

```sh
scripts/benchmarks/memory.sh 512:900:512:256:320
SIM_ORDERS=600 SIM_RIDERS=200 scripts/benchmarks/memory.sh 512:900:512:256:320
VIEWS='300 600 1000 2000' scripts/benchmarks/memory.sh 512:900:512:256:320
```

# History

- 2026-12-25: written, measured, and the limit for Caddy corrected.
- 2026-12-25: numbers from the real server added. It has 4 GB, because at Azure 2 GB cost nearly the same.
- 2026-12-25: approved by the owner.
