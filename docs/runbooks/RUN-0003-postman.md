---
id: RUN-0003
title: Trying the API with Postman
type: runbook
status: draft
visibility: public
summary: Import the Postman collection, log in as each role, and run all requests from the command line.
code: [postman, scripts/run-postman.sh]
tests: []
related: [RUN-0001, SPEC-0001, SPEC-0002, SPEC-0008]
supersedes: []
superseded_by: []
---

# Purpose and prerequisites

The collection holds every endpoint with an example and its main errors. Each request checks its own answer. It is for trying the API by hand; the automated tests remain the proof that the rules hold.

Needs the running application and the demo users of RUN-0001.

# Steps

1. In Postman, import both files of `postman/` and choose the environment **Local**.
2. Set `seed_password` and `admin_password` to the values of `TOMATO_SEED_PASSWORD` and `TOMATO_ADMIN_PASSWORD` in `.env`. Keep them as local values; do not share them.
3. Send the four login requests in the folder **Auth**. Each saves its token, and the other requests use it.

# Verification

`scripts/run-postman.sh` sends all requests and ends with 0 failed. It needs Node.js and `jq`. `scripts/run-postman.sh Users` runs one folder, after the logins.

# Troubleshooting

- 401 on a request that worked before: tokens are valid for 24 hours. Send the login again.
- Login gives 400 or 401: a password of the environment is missing or wrong.
- The evaluation hook gives 401: it is off, see `TOMATO_EVAL_ENABLED`.
- An order request gives 400 for `restaurant_id`: send "Who am I, as restaurant" in the folder Auth once. It saves the ID.
- Each run adds users and orders. `docker compose down -v` empties the database, with everything in it.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| One collection with a folder per feature | One collection per feature | Smaller units to share | Login and environment would be repeated in each, and stories cross features | A feature is used by other people on its own |
| Requests written by hand | Generate them from the OpenAPI description | Never forgets an endpoint | No checks, no login flow, no error cases, and a new generation overwrites what was added | There are too many endpoints to maintain |
| Files in Git are the source | Only in Postman | Nothing to keep equal | No history next to the code, and nobody else could use it | Several people edit in Postman |
| Passwords and tokens as local values | Stored in the shared environment | Works at once on every computer | Secrets would be in a cloud account and in the repository | No reason expected |

# History

- 2026-12-23: drafted. Not approved.
