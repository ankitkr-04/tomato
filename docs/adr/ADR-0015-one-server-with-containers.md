---
id: ADR-0015
title: One small server with containers
type: adr
status: approved
visibility: public
summary: Why the whole system runs in three containers on one virtual machine in India, and not on a platform, in a cluster, or with a managed database.
code: [deploy, Dockerfile]
tests: []
related: [ADR-0001, ADR-0002, ADR-0007, BENCH-0009, RUN-0004]
supersedes: []
superseded_by: []
---

# Context

The system needs a public address with HTTPS that works without anybody until 31 January 2027. The load is known: 300 orders in 2 minutes with 100 riders, and live views that stay open for an hour. The budget is private, and one person looks after it.

# Decision

One virtual machine with three containers: Caddy, the application, PostgreSQL. They are described in one Compose file and brought there by one script. How it works: [How we deploy](../DEPLOYMENT.md).

# Alternatives considered

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| One virtual machine | A platform such as App Runner, Container Apps, App Service | No system to look after | They end a connection after 2 to 4 minutes, so a live view would break (ADR-0007) | They allow long connections |
| | Kubernetes | Several copies, new versions without a break | The cluster would need more memory than the application, and one copy has nothing to balance | Several services or servers |
| | Two machines | One may fail | Needs a second database that follows the first, and a load balancer: more than twice the price | Real customers |
| The database on the same machine | A managed PostgreSQL | Backups and updates by others | Costs more than the whole server, and PostgreSQL 19 is too new for most | Real customers |
| Containers | Java, PostgreSQL and Caddy installed on the system, with systemd | Saves the memory of Docker, 100 to 350 MB | One file describes the whole server and can be tried on a laptop, exactly as it runs there | Memory gets short |
| The image is built on the server from a finished jar | Build it on the laptop and send it through a registry | Nothing to do on the server | One more account. A jar runs on every kind of processor, an image does not | Several servers |
| Caddy | nginx with certbot | Better known | Gets and renews certificates by itself and passes events on without extra settings | No reason expected |
| A short break for each new version | Two versions side by side | No break | Twice the memory; a live view has to reconnect either way | New versions while people order |
| A script started by hand | GitHub deploys after each push | Cannot be forgotten | GitHub would need a key to the server, and one person deploys | Several developers |
| Azure, Hyderabad, 2 processors and 4 GB | AWS Mumbai, `t4g.small` with 2 GB and ARM | Cheaper by the price lists we read | An account at Azure was ready, and the machine has the same kind of processor as the laptop where everything was measured | The price matters more |
| | Azure with 2 GB | A little cheaper | One processor instead of two for nearly the same price | No reason expected |

# Consequences

- Everybody can start the whole server on a laptop, with the same limits. That is how a proxy with too little memory was found before the first deployment (BENCH-0009).
- **Price: one point of failure.** When the machine stops, everything stops. A restart takes 30 seconds; a lost machine means a new one from the last backup.
- The size can be changed while the machine is stopped.
- The application itself could run twice without a change to orders and dispatch, because all locks are in the database (ADR-0001). Rate limits and the number of streams would then count for each copy.

# Enforcement and verification

- Memory of the three containers up to four times the expected load: BENCH-0009.
- First deployment, load, restart and backup on the real server: RUN-0004.

# Open questions

None.

# History

- 2026-12-25: proposed, after the first deployment. The rejected options stood in RUN-0004 before.
- 2026-12-25: approved by the owner.
