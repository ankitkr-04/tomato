---
id: RUN-0003
title: Trying the API with Postman
type: runbook
status: approved
visibility: public
summary: Import the Postman collections, log in as each role, and run all requests from the command line.
code: [postman, scripts/run-postman.sh]
tests: []
related: [RUN-0001, SPEC-0001, SPEC-0002, SPEC-0003, SPEC-0004, SPEC-0005, SPEC-0006, SPEC-0007, SPEC-0008]
supersedes: []
superseded_by: []
---

# Purpose and prerequisites

The collection **Tomato Live API** holds every endpoint with an example and its main errors. **Tomato Live Scenarios** tells whole stories, such as an order that is cancelled before its payment arrives. Each request checks its own answer. It is for trying the API by hand; the automated tests remain the proof that the rules hold.

Needs the running application and the demo users of RUN-0001.

# Steps

1. In Postman, import the files of `postman/` and choose the environment **Local**, or **Server** for the public server.
2. Set `seed_password`, `admin_password` and `payment_webhook_secret` to the values of `TOMATO_SEED_PASSWORD`, `TOMATO_ADMIN_PASSWORD` and `TOMATO_PAYMENT_WEBHOOK_SECRET` in `.env`. Keep them as local values; do not share them. For **Server**, `seed_password` is the public one of the [test logins](../../README.md#test-logins).
3. Send the four login requests in the folder **Auth**. Each saves its token, and the other requests use it. The stories need no login, but the evaluation hook (`TOMATO_EVAL_ENABLED=true`).

# Verification

`scripts/run-postman.sh` sends all requests of both collections, each with 0 failed at its end. It needs Node.js and `jq`. `scripts/run-postman.sh Users` runs one folder, after the logins.

# Troubleshooting

- 401 on a request that worked before: tokens are valid for 24 hours. Send the login again.
- Login gives 400 or 401: a password of the environment is missing or wrong.
- A payment gives 401 `INVALID_SIGNATURE`: `payment_webhook_secret` differs from the one of the application, or the clocks are more than 5 minutes apart.
- The evaluation hook gives 401: it is off, see `TOMATO_EVAL_ENABLED`.
- An order request gives 400 for `restaurant_id`: send "Who am I, as restaurant" in the folder Auth once. It saves the ID.
- Each run adds users and orders. `docker compose down -v` empties the database, with everything in it.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| One collection with a folder per feature | One collection per feature | Smaller units to share | Login and environment would be repeated in each, and stories cross features | A feature is used by other people on its own |
| Stories in a second collection | Folders in the first one | One file to import | The first is sorted by endpoint for looking things up; a story repeats many endpoints | No reason expected |
| Requests written by hand | Generate them from the OpenAPI description | Never forgets an endpoint | No checks, no login flow, no error cases, and a new generation overwrites what was added | There are too many endpoints to maintain |
| Files in Git are the source | Only in Postman | Nothing to keep equal | No history next to the code, and nobody else could use it | Several people edit in Postman |
| Passwords and tokens as local values | Stored in the shared environment | Works at once on every computer | Secrets would be in a cloud account and in the repository | No reason expected |

# History

- 2026-12-23: drafted. Not approved.
- 2026-12-24: payments and the second collection added.
- 2026-12-24: rider locations added.
- 2026-12-24: offers added; one story now goes from the order to the door.
- 2026-12-24: live tracking added; the story ends with the live view.
- 2026-12-24: approved by the owner.
- 2026-12-25: the environment "Server" added. Both collections ran against the public server: 95 requests, 0 failed.
- 2026-12-25: AI support added; the customer of the story asks where the food is.
