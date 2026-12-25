# Working on the code

For somebody who wants to run, read or change this project. The parts and the reasons behind them: [ARCHITECTURE.md](../ARCHITECTURE.md).

## Set up once

Needs JDK 27 and Docker with Compose.

```sh
git clone https://github.com/ankitkr-04/tomato.git
cd tomato
git config core.hooksPath .githooks
cp .env.example .env
```

In `.env`, set `TOMATO_DB_PASSWORD`, `TOMATO_JWT_SECRET` (output of `openssl rand -base64 48`), `TOMATO_PAYMENT_WEBHOOK_SECRET`, and `TOMATO_EVAL_ENABLED=true` for the simulator. Without a key for Gemini, set `TOMATO_AI_PROVIDERS=none`.

## Every day

| Task | Command |
|---|---|
| Start the database | `docker compose up -d --wait` |
| Start the application, then open <http://localhost:8080/docs> | `./gradlew bootRun` |
| Demo users for each role ([needs three more settings](runbooks/RUN-0001-local-postgresql.md#demo-users)) | `scripts/seed.sh` |
| Repair the formatting | `./gradlew spotlessApply` |
| Quick tests, without Docker | `./gradlew fastTest` |
| Everything that a push checks | `./gradlew check` |
| Play an evening | `./simulator.py` |
| Look into the database | `docker exec -it tomato-pgsql19 psql -U tomato tomato` |
| Stop the database and keep its data | `docker compose stop` |

## Where things are

| Folder | What is in it |
|---|---|
| `src/main/java/com/indiaai/tomato` | One package for each feature: `auth`, `orders`, `payments`, `riders`, `dispatch`, `tracking`, `support`, `limits`, `evaluation`, and `common` for what all need |
| `src/main/resources/application.yaml` | Every setting with its default |
| `src/main/resources/db/migration` | The database, step by step |
| `src/test/java` | The same packages, and `testing` with the helpers |
| `postman/`, `simulator.py`, `scripts/` | Trying, playing and measuring from outside |
| `deploy/`, `Dockerfile` | The server |
| `docs/` | Everything written, [start here](README.md) |

Inside a package a request always takes the same way:

```mermaid
flowchart LR
    api["...Api<br/>text for /docs"] -. describes .-> controller["...Controller<br/>HTTP in, HTTP out"]
    controller --> service["...Service<br/>rules and transaction"]
    service --> repository["...Repository<br/>SQL"]
    repository --> db[(PostgreSQL)]
```

A package shows the others only what they need. `dispatch`, for example, may lock an order and set its rider, but cannot see the rest of `orders`.

## How we write code

| Rule | Why |
|---|---|
| Plain SQL with `JdbcClient`, no JPA | The locks are the heart of this project, so they must be visible ([ADR-0003](adr/ADR-0003-plain-sql-explicit-transactions.md)) |
| A transaction starts and ends visibly, with `TransactionTemplate` | Everybody sees what is saved together. No call to another system inside it |
| Times that decide something come from the database | One clock for all |
| Records for data, no Lombok | Java can do it |
| Limits and times are settings, with their default in `application.yaml` and a line in `.env.example` | They can be changed without touching code |
| What must always be true is **not** a setting | Nobody should be able to switch it off |
| A refusal is `ApiException` with an `ErrorCode` | One format for all errors |
| Comments say why, not what | What it does stands in the code |

## Adding an endpoint

1. Describe it in the specification of its feature: fields, refusals, what happens when it is sent twice.
2. Write it along the way above. The controller stays thin.
3. Add its role in [SecurityConfig](../src/main/java/com/indiaai/tomato/auth/SecurityConfig.java). Without a line it needs a login, but any role may use it.
4. Run the tests. `AccessMatrixTests` and `DocsAndHealthTests` now fail until you have listed who may use it and how it can fail.
5. Write the tests of its rules ([How we test](TESTING.md#adding-a-test)).
6. Add it to the Postman collection and to [Using the API](API.md).

## Changing the database

Add a new file such as `V8__what_it_does.sql` to `src/main/resources/db/migration`. It runs at the next start. **Never edit a file that is there already:** the server has run it, and the application does not start when a file has changed.

## Before a commit and a push

Two Git hooks check the staged or pushed files, not the working folder: formatting, warnings and fast tests at a commit, all tests at a push ([RUN-0002](runbooks/RUN-0002-development-checks.md)). Messages follow Conventional Commits, such as `fix: release the place when an offer expires`, with one concern in each commit.

A design decision gets a [decision record](README.md#decisions) with the options that were rejected.

## If something does not work

| What you see | Usual cause |
|---|---|
| The application stops at once and names a setting | It is missing in `.env`, or too short |
| Port 5433 is in use | Set `TOMATO_DB_PORT` in `.env` |
| A changed database password has no effect | It is used only when the volume is created. `docker compose down -v` creates a new one and **deletes all local data** |
| Tests fail at once with "Could not find a valid Docker environment" | Docker is not running |
| `POST /api/eval/actors` answers 401 | `TOMATO_EVAL_ENABLED` is not `true` |
| Support always answers with the same kind of sentence | No key for Gemini, or the free daily limit is used up |

More: [local database](runbooks/RUN-0001-local-postgresql.md), [server](runbooks/RUN-0004-deployment.md).
