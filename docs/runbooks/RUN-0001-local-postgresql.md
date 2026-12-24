---
id: RUN-0001
title: Local PostgreSQL 19 and demo users for development
type: runbook
status: approved
visibility: public
summary: Start, stop, inspect and reset the development database container, and fill it with demo users and orders.
code: [docker-compose.yml, docker/postgres/init/01-extensions.sql, .env.example, scripts/seed.sh]
tests: []
related: [ADR-0002, RUN-0002]
supersedes: []
superseded_by: []
---

# Purpose and prerequisites

One PostgreSQL 19 container for local development. The application runs on the host. Requires Docker with Compose. Automated tests do not use it; they start their own container.

| Item | Value |
|---|---|
| Container | `tomato-pgsql19` |
| Volume | `tomato_pgsql19_data`, mounted at `/var/lib/postgresql` |
| Network | `tomato_net` |
| Address | `localhost:5433`, bound to 127.0.0.1 only |

# Steps

1. `cp .env.example .env`, then set `TOMATO_DB_PASSWORD`, `TOMATO_JWT_SECRET` and `TOMATO_PAYMENT_WEBHOOK_SECRET`. `.env` is git-ignored.
2. `docker compose up -d --wait`. The container reports healthy in about 10 seconds on first start.
3. JDBC URL: `jdbc:postgresql://localhost:5433/tomato`, with user and password from `.env`.
4. `docker compose stop` stops it and keeps the data.

## Demo users

Set `TOMATO_ADMIN_USERNAME`, `TOMATO_ADMIN_PASSWORD` and `TOMATO_SEED_PASSWORD` in `.env`, start the application with `./gradlew bootRun`, then run `scripts/seed.sh`. It needs `curl`, `jq` and Node.js.

It creates `customer1`, `customer2`, `restaurant1`, `restaurant2`, `rider1` (carries 2 orders) and `rider2` (carries 1), all with the password `TOMATO_SEED_PASSWORD`. It also places three orders of `customer1` at `restaurant1`, one cancelled and one paid, and prints their IDs. It can be repeated and only talks to this machine.

# Verification

`docker exec tomato-pgsql19 sh -c 'psql -U "$POSTGRES_USER" "$POSTGRES_DB" -c "select version()"'` prints PostgreSQL 19.

# Diagnostics

- `docker compose logs -f postgres` shows statements over 200 ms and lock waits over 500 ms.
- Slowest statements: `select calls, round(mean_exec_time::numeric, 2) as ms, query from pg_stat_statements order by total_exec_time desc limit 10;`
- Who blocks whom: `select pid, pg_blocking_pids(pid), state, query from pg_stat_activity where cardinality(pg_blocking_pids(pid)) > 0;`

`fsync` and `synchronous_commit` stay on, so commit behaviour matches production.

The init script in `docker/postgres/init` only adds `pg_stat_statements` for these queries. Tables come from Flyway when the application starts.

# Rollback and recovery

`docker compose down -v` **permanently deletes the development data**. The next start creates an empty database; run `scripts/seed.sh` again for the demo users.

# Troubleshooting

- Port in use: set `TOMATO_DB_PORT` in `.env`.
- A changed password or init script has no effect: both are applied only when the volume is first created.
- Transactions left idle for 30 seconds are ended by the server. When pausing in a debugger, expect that.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| A script that creates demo users through the API | A Flyway migration with the users | Runs by itself | It would also run on the server and create accounts with a known password there | No reason expected |
| A script that creates demo users through the API | A class that inserts them at startup in the `local` profile | No extra step | Code for demo accounts would be part of the deployed application, one wrong profile away from running | No reason expected |
| A script that creates demo users through the API | An SQL file | Fast, no running application needed | It needs ready-made password hashes and skips the rules of the application, so it can create impossible data | Large amounts of data are needed, as for a benchmark |
| A script that creates demo users through the API | Only the evaluation hook | Exists already | Its users have no username or password, and new ones appear on each call | No reason expected |

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-23: demo users added.
- 2026-12-23: demo orders added.
- 2026-12-24: a paid demo order added.
- 2026-12-24: approved by the owner.
