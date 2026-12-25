---
id: RUN-0004
title: Deploying to one small server
type: runbook
status: draft
visibility: public
summary: From an empty AWS or Azure account to a running server with HTTPS, a nightly backup and a check from outside, and how to remove everything at the end.
code: [Dockerfile, .dockerignore, deploy, scripts/benchmarks/memory.sh]
tests: []
related: [ADR-0001, ADR-0002, BENCH-0009, SPEC-0005, SPEC-0008, TEST-0003, RUN-0001]
supersedes: []
superseded_by: []
---

Used for the first deployment on 25 December 2026: Azure, India South Central, `B2als_v2`, Ubuntu 24.04 x64. All steps worked as written.

| Tried on the server | Result |
|---|---|
| `setup-server.sh`, `deploy.sh`, certificate from Let's Encrypt | Certificate a few seconds after the start; until then the first requests fail |
| The load of the organisers from a phone connection | 300 of 300 delivered, no rule broken ([TEST-0003](../testing/TEST-0003-simulator.md)). At least 2,580 MB of memory available, no swapping, at most 42 % processor |
| Restart of the server without logging in | Back after 30 seconds with all orders |
| Backup by hand; ports 5432 and 8080 from outside | Works; closed |

**Not tried on the server:** the restore (on a laptop: the same number of orders, events, users and payments), the nightly plan of the backup, an ARM processor, AWS.

# When to use

For the first deployment, for a new version, and when the server has a problem.

# What runs there

Three containers from [deploy/compose.yaml](../../deploy/compose.yaml): Caddy with HTTPS, the application, PostgreSQL 19. Only Caddy has open ports. Everything is in `/opt/tomato`.

# 1. The server

| | AWS | Azure |
|---|---|---|
| Region | Mumbai, `ap-south-1` | Central India (Pune) |
| Machine | `t4g.small` (2 GB, ARM) | `B2als_v2` (2 AMD processors, 4 GB) |
| Disk | 20 GB `gp3`, deleted with the machine | 32 GB standard SSD |
| System | Official Debian 13 arm64 image | Ubuntu Server 24.04 LTS, x64 |
| Address | An Elastic IP | A static public IP |
| Open ports | TCP 22, 80, 443 and UDP 443. **Nothing else** | The same |

- **Take the paid plan on the first day,** with a budget and an alert. A free plan switches the server off when its credit or time ends.
- **2 GB are enough:** all three containers together used 670 MB with twice the expected load (BENCH-0009). The size can be changed later while the machine is stopped.
- **Azure has no sensible machine with 2 GB:** `B1ms` has one processor and costs ₹2.08 an hour, `B2als_v2` with two processors and 4 GB ₹2.29 (price list of Azure, Central India, 25 December 2026, without tax). South and West India cost about twice as much.
- At Azure, turn off "auto-shutdown" and do not take a "Spot" machine: both would end the live link.
- Look at the prices in the calculator of the provider on the day you order. They change.
- Machines of this kind save up processor time while they are idle. A new one has little, so do not test the full load in the first minutes.

# 2. The name

Point the DNS entry (type A) of a name to the address, **before** the first start. Caddy asks for a certificate then, and only a few failed attempts an hour are allowed.

Azure gives a free name for an address: `NAME.centralindia.cloudapp.azure.com`. Avoid `nip.io`, `sslip.io` and `duckdns.org`, because all their users share one limit for certificates.

# 3. Prepare the server, once

From the project folder. `USER` is `admin` on Debian at AWS and `ubuntu` on Ubuntu; at Azure you choose it.

```sh
scp deploy/setup-server.sh USER@SERVER:
ssh USER@SERVER sudo ./setup-server.sh USER
```

It installs Docker, adds 2 GB of swap, allows SSH only with keys, switches security updates on, with a restart at 04:00 when a new kernel needs it, and plans the nightly backup.

Then the settings. They exist only on the server:

```sh
scp deploy/.env.example USER@SERVER:/opt/tomato/.env
ssh USER@SERVER
chmod 600 /opt/tomato/.env
nano /opt/tomato/.env
```

# 4. Deploy, also every new version

```sh
deploy/deploy.sh USER@SERVER
```

It builds the jar here, copies it, builds the image on the server and waits until everything is healthy. The application is away for about 15 to 30 seconds and open live views reconnect. Flyway updates the database at the start.

**The way back** to the version before, if the new one did not change the database:

```sh
cd /opt/tomato && docker tag tomato:previous tomato && docker compose up --detach --no-build --wait
```

# 5. Check it

1. **Warm it up and see the whole flow.** Java is slow for its first seconds after each start:
   ```sh
   SIM_ORDERS=20 SIM_RIDERS=15 SIM_SILENT_RIDERS=2 SIM_SECONDS=2 SIM_SPEED=200 ./simulator.py https://NAME
   ```
2. `https://NAME/docs` opens, and "Try it out" sends to `https`.
3. A live view that stays quiet for three minutes is still open: `curl -N https://NAME/api/orders/ID/track -H "Authorization: Bearer TOKEN"`. A comment comes every 15 seconds.
4. One question to `POST /api/support/ask` says `"answered_by": "MODEL"`.
5. **The load of the organisers:** `SIM_ORDERS=300 SIM_SECONDS=120 ./simulator.py https://NAME`. On the server at the same time `vmstat 1` (`si` and `so` stay at 0) and `docker stats`. Afterwards `sudo dmesg | grep -i oom` finds nothing. If memory is short, stop the machine, choose the size with 4 GB and start it again.
6. Restart it and do not log in: `sudo reboot`. After two minutes the first check works again.
7. From outside, only 22, 80 and 443 are open: `nmap -Pn -p 22,80,443,5432,8080 NAME`.
8. A free service asks `https://NAME/actuator/health` every few minutes and sends a mail when it fails.

# 6. Backup

Every night at 03:30, the last 7 in `/opt/tomato/backups`. They are on the same disk, so copy one to another computer from time to time:

```sh
scp USER@SERVER:'/opt/tomato/backups/*.dump' .
```

**Restore** into the empty database of a new server. The application must not run:

```sh
docker compose up --detach --wait postgres
docker compose exec -T postgres pg_restore --username tomato --dbname tomato --exit-on-error < backups/FILE.dump
docker compose up --detach --wait
```

# If something is wrong

| What you see | Look at | Usual cause |
|---|---|---|
| No answer at all | `docker compose ps` | A container starts again and again: `docker compose logs --tail 50 app` |
| Every request times out, but nothing was killed and no log has an error | `grep refault_file /sys/fs/cgroup/memory.stat` in each container, twice | A container has too little memory for its own program and reads it from the disk again and again: raise its limit in `.env` |
| SSH: "Connection timed out", but the web ports answer | `ssh` to another server, such as `github.com` | Some mobile providers block port 22. Let SSH listen on a second port and open it in the firewall |
| 502 | The same | The application is starting, or has stopped |
| Certificate error | `docker compose logs caddy` | The DNS entry does not point to the server, or port 80 is closed |
| 503 with `BUSY` | `docker compose logs --tail 50 postgres` | The database is stopped or a query holds a lock |
| Everything is slow | The processor credit of the machine in the console | The saved processor time is used up |
| Support answers with the fixed text | `docker compose logs app`, look for `support` | Key missing, or the daily limit of the free model is reached |

# At the end

Copy a last backup first. Shutting the machine down does **not** stop the bill.

- **AWS:** terminate the machine, delete volumes and snapshots that are left, **release the Elastic IP**, and look at the bill after two days.
- **Azure:** delete the whole resource group.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Three containers | Java, PostgreSQL and Caddy installed on the system, with systemd | Saves the memory of Docker, 100 to 350 MB | One file describes the whole server and can be tried on a laptop, exactly as it runs there | 2 GB turn out to be too little. Measured: they are enough |
| Build the image on the server from a finished jar | Build it here and send it through a registry | Nothing to do on the server | Needs an account more. The laptop is Intel and the server ARM, but a jar runs on both | Several servers |
| The database on the same machine | A managed PostgreSQL | Backups and updates by others | Costs more than the whole server, and PostgreSQL 19 is too new for most | Real customers |
| Caddy | nginx with certbot | Better known | Gets and renews certificates by itself and passes events on without extra settings | No reason expected |
| A short break for each new version | Two versions side by side | No break | Twice the memory; a live view has to reconnect either way | New versions while people order |
| A virtual machine | App Runner, Container Apps, App Service | No system to look after | They end a connection after 2 to 4 minutes, so a live view would break | They allow long connections |

# History

- 2026-12-25: written.
- 2026-12-25: first deployment, on Azure.
