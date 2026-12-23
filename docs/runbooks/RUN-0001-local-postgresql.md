---
id: RUN-0001
title: Local PostgreSQL 19 for development
type: runbook
status: draft
visibility: public
summary: Start, stop, inspect and reset the development database container.
code: [docker-compose.yml, docker/postgres/init/01-extensions.sql, .env.example]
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

1. `cp .env.example .env`, then set `TOMATO_DB_PASSWORD` and `TOMATO_JWT_SECRET`. `.env` is git-ignored.
2. `docker compose up -d --wait`. The container reports healthy in about 10 seconds on first start.
3. JDBC URL: `jdbc:postgresql://localhost:5433/tomato`, with user and password from `.env`.
4. `docker compose stop` stops it and keeps the data.

# Verification

`docker exec tomato-pgsql19 sh -c 'psql -U "$POSTGRES_USER" "$POSTGRES_DB" -c "select version()"'` prints PostgreSQL 19.

# Diagnostics

- `docker compose logs -f postgres` shows statements over 200 ms and lock waits over 500 ms.
- Slowest statements: `select calls, round(mean_exec_time::numeric, 2) as ms, query from pg_stat_statements order by total_exec_time desc limit 10;`
- Who blocks whom: `select pid, pg_blocking_pids(pid), state, query from pg_stat_activity where cardinality(pg_blocking_pids(pid)) > 0;`

`fsync` and `synchronous_commit` stay on, so commit behaviour matches production.

The init script in `docker/postgres/init` only adds `pg_stat_statements` for these queries. Tables come from Flyway when the application starts.

# Rollback and recovery

`docker compose down -v` **permanently deletes the development data**. The next start creates an empty database.

# Troubleshooting

- Port in use: set `TOMATO_DB_PORT` in `.env`.
- A changed password or init script has no effect: both are applied only when the volume is first created.
- Transactions left idle for 30 seconds are ended by the server. When pausing in a debugger, expect that.

# History

- 2026-12-22: drafted. Not approved.
