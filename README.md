# Tomato Live

Backend for order dispatch and live tracking: customers order, restaurants prepare, riders deliver. Java 27, Spring Boot 4.2, PostgreSQL 19.

## Status

| Part | State |
|---|---|
| Login, roles, validation, one error format | Done |
| Evaluation hook that creates test actors | Done |
| Orders, payments, rider locations, dispatch, live tracking, AI support | Planned, see the [specifications](docs/README.md) |

## Run it

Needs JDK 27 and Docker with Compose.

```sh
cp .env.example .env
```

In `.env`, set `TOMATO_DB_PASSWORD`, and set `TOMATO_JWT_SECRET` to the output of `openssl rand -base64 48`. Then:

```sh
docker compose up -d --wait
./gradlew bootRun
```

- API page: <http://localhost:8080/docs>
- Health: <http://localhost:8080/actuator/health>

## Try it

- [Demo users for each role](docs/runbooks/RUN-0001-local-postgresql.md#demo-users), created by `scripts/seed.sh`
- [Postman collection](docs/runbooks/RUN-0003-postman.md) with every endpoint
- `POST /api/eval/actors` returns test actors with tokens. It exists only with `TOMATO_EVAL_ENABLED=true`

## Test it

```sh
./gradlew check
```

The tests start their own PostgreSQL 19 in Docker. See [formatting, linting and Git hooks](docs/runbooks/RUN-0002-development-checks.md).

## How it is built

One deployable application with one package per feature, and PostgreSQL as the only stateful service. The [documentation](docs/README.md) holds the decisions with their rejected alternatives, the domain rules and the specifications.
