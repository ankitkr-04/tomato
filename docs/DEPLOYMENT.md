# How we deploy

What happens between a change on a laptop and <https://tomato.ankitkr.dev>, and why it is done this way. The commands, step by step and for a new server, stand in [RUN-0004](runbooks/RUN-0004-deployment.md). Why one server and not something bigger: [ADR-0015](adr/ADR-0015-one-server-with-containers.md).

## In one minute

One virtual machine runs three containers. One command on the laptop brings a new version there:

```sh
deploy/deploy.sh USER@SERVER
```

```mermaid
flowchart LR
    subgraph laptop [Laptop]
        code[Code] -- Gradle --> jar[tomato.jar]
    end
    subgraph server [Server, folder /opt/tomato]
        image[Image tomato] --> app[Application]
        caddy[Caddy] --> app --> db[(PostgreSQL 19)]
        db -- 03:30 --> dump[Backup]
    end
    jar -- rsync over SSH --> image
    people((Customers, riders,<br/>restaurants)) -- HTTPS 443 --> caddy
    app -- facts to word --> ai[Gemini]
```

## The server

| What | Ours |
|---|---|
| Machine | Azure `B2als_v2`: 2 processors, 4 GB of memory, 30 GB disk, Ubuntu 24.04 |
| Place | Hyderabad (India South Central), near the users |
| Name | `tomato.ankitkr.dev`, a DNS entry of type A that points to a fixed address |
| Certificate | Let's Encrypt. Caddy asks for it at the first start and renews it by itself |

4 GB are more than needed: with twice the expected load all three containers together use 670 MB ([BENCH-0009](benchmarks/BENCH-0009-memory-of-the-whole-system.md)). At Azure a machine with 2 GB costs nearly the same.

## The three containers

All of them stand in one file, [deploy/compose.yaml](../deploy/compose.yaml).

| Container | Task | Memory at most | Reached from |
|---|---|---|---|
| `caddy` | HTTPS, and passing requests on. Sends each event of a live view at once | 320 MB | The internet: 80 and 443 |
| `app` | The Spring Boot application | 900 MB, of it 512 for the Java heap | Only Caddy |
| `postgres` | All data | 512 MB | Only the application |

- **They start in order:** first the database, then the application when the database answers, then Caddy when the application is healthy.
- **They start again by themselves** after a crash and after a restart of the server.
- **The limits are ceilings, not reservations.** One container that goes wrong cannot take the memory of the others.
- **Data survives** a new version, because the database and the certificates are in volumes outside the containers.

## What `deploy.sh` does

| Step | Where | What | Why like this |
|---|---|---|---|
| 1 | Laptop | Checks that the settings exist on the server, and says when something is not committed | Nothing is changed before it can work |
| 2 | Laptop | Builds the jar with Gradle | A small server would be busy with it for minutes |
| 3 | Laptop to server | Copies the jar and the files of `deploy/`, only what has changed | Goes over SSH, no other service is needed |
| 4 | Server | Names the present image `tomato:previous` | The way back |
| 5 | Server | Puts the jar into a new image and replaces the application | The database and Caddy keep running |
| 6 | Server | Waits until the health check says `UP` | An error is seen at once, not by the first customer |

At its start the application brings the database to the newest version with Flyway. Migrations that ran on the server are never edited; a change is a new file.

**The break:** for 15 to 30 seconds the application does not answer. Open live views end cleanly and reconnect. Orders that wait for a rider are not lost, because the queue is a table.

**The way back** takes one line and about the same time. It works when the new version did not change the database. Otherwise the old version may not understand what the new one has written.

The tests run before, not on the server: every push to GitHub runs all of them first ([How we test](TESTING.md)).

## Settings and secrets

- They stand in one file on the server, `/opt/tomato/.env`, which only its owner can read. It is not in Git and not in the image. [deploy/.env.example](../deploy/.env.example) shows which ones are needed.
- The passwords of database and admin and the key for the tokens were made on the server with `openssl rand`, so they never were anywhere else.
- Every other setting of [.env.example](../.env.example) can be added there. The application reads the file when its container is made again: `docker compose up --detach`.
- Two values are open on purpose, because the organisers prescribe them: the secret of the payment events and the switch for test users.

## What protects the server

| Against | What we do |
|---|---|
| Somebody who tries doors | Only SSH, 80 and 443 are open. Database and application have no port to the outside |
| Guessed passwords for the server | SSH accepts keys only, and never the user `root` |
| Old software | Security updates install themselves. If a new kernel needs a restart, it happens at 04:00 |
| A break-in into a container | No container may gain rights. The application runs as a user without rights, and its file system is read-only |
| Reading along | HTTPS everywhere, TLS 1.3, and browsers are told to use nothing else |
| A full disk | Logs are limited to 30 MB for each container, backups to 7 days |

What protects the data inside the application: [Security](SECURITY_DESIGN.md).

## Backup

Every night at 03:30 the whole database goes into one file, except the positions of riders, which are worthless after a minute. The last 7 days are kept.

**Honest limit:** the files are on the same disk as the database. They help against a mistake, not against the loss of the machine. For that, copy one to another computer.

## If something breaks

| What | What happens | What is lost |
|---|---|---|
| The application crashes | Docker starts it again; it took 7 seconds to start | Nothing. Each step is a transaction that has happened or has not |
| The server restarts | Everything comes back without anybody logging in. Tried: 30 seconds | Positions of riders, at most 5 seconds long |
| The database stops | Requests get 503 with `Retry-After` after 3 seconds | Nothing |
| Gemini does not answer | Support sends a fixed text from the same facts | Nicer wording |
| The machine is gone | A new one from the scripts and the last backup | Everything since the backup |

## What was tried

On the real server, 25 December 2026: the load of the organisers (300 of 300 orders delivered, no rule broken, at most 42 % of the processors, more than 2.5 GB of memory free), all 95 requests of the Postman collections, a real AI answer, a restart, a backup, and a live view in which nothing happened for more than 3 minutes. The restore was tried on a laptop. Full table: [RUN-0004](runbooks/RUN-0004-deployment.md).

## What we do not have

- **A second server.** One machine is one point of failure ([ADR-0015](adr/ADR-0015-one-server-with-containers.md)).
- **Deployment by GitHub.** One person deploys by hand with one command. A pipeline would need a key to the server at GitHub.
- **An alarm.** `/actuator/health` is made for it, but no service asks it yet.
