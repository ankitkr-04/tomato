# Security policy

## Report a problem

Please do not open a public issue. Use **Report a vulnerability** on the [Security page](https://github.com/ankitkr-04/tomato/security) of this repository; only the maintainer sees it. Helpful: the request you sent, the answer you got, and what you expected.

Only the newest version of `main` is maintained. It is also the version that runs on <https://tomato.ankitkr.dev>.

## Trying it on the live server

You may, with your own test users: `POST /api/eval/actors` creates them. Please send no load, and do not touch the server behind the application.

## Open on purpose

This is a hackathon project without real customers or payments. These are known and need no report:

- the passwords of the test logins in the [README](README.md#test-logins)
- `POST /api/eval/actors`, which gives out tokens for test users
- the webhook secret `whsec_aiopen_r2_test`

How login, roles, payments and secrets are protected, and what is still missing: [Security design](docs/SECURITY_DESIGN.md).
