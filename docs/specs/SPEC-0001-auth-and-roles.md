---
id: SPEC-0001
title: Authentication, roles, validation and errors (M1)
type: spec
status: approved
visibility: public
summary: Signed tokens for four roles, a small password login, who may call what, input validation, and one error format for every failure.
code: [src/main/java/com/indiaai/tomato/auth, src/main/java/com/indiaai/tomato/common, src/main/resources/db/migration/V1__accounts.sql, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/auth, src/test/java/com/indiaai/tomato/AccessMatrixTests.java, src/test/java/com/indiaai/tomato/ErrorFormatTests.java, src/test/java/com/indiaai/tomato/DocsAndHealthTests.java]
related: [ADR-0001, ADR-0003, DOM-0001, DOM-0003, SPEC-0002, SPEC-0005, SPEC-0008]
supersedes: []
superseded_by: []
---

# Goal and scope

Every request is made by a known customer, restaurant, rider or admin. Each caller sees only what their role may see, and every failure has the same JSON shape.

In scope: tokens, login, creating accounts, role checks, the ownership rule that later endpoints follow, validation, errors, API documentation, health.

Out of scope: open sign-up, password change or recovery, ending a token early, several staff accounts per restaurant, limiting repeated login attempts.

# Contract

All JSON fields use `snake_case`.

| Endpoint | Caller | Success |
|---|---|---|
| `POST /api/auth/login` | Anyone | 200 |
| `GET /api/me` | Any logged-in user | 200 |
| `POST /api/users` | Admin | 201 |
| `GET /`, `GET /docs` and the OpenAPI description | Anyone | Documentation page; both addresses lead to it |
| `GET /actuator/health` | Anyone | `{"status": "UP"}`, no details |

**Login:** `{"username", "password"}` returns `{"token", "expires_at", "user": {"id", "role"}}`.

**Me:** returns `{"id", "role"}`.

**Create account:** `{"username", "password", "role", "capacity", "location": {"lat", "lng"}}` returns `{"id", "username", "role"}`.

- `role` is `CUSTOMER`, `RESTAURANT` or `RIDER`. An admin cannot be created through the API.
- `capacity` is only for riders, default 2.
- `location` is required for a restaurant, optional for a customer, and refused for a rider, whose position comes from pings.

**First admin:** created at startup from `TOMATO_ADMIN_USERNAME` and `TOMATO_ADMIN_PASSWORD`. If that username exists, nothing changes. If neither variable is set, there is no admin.

## Token

`Authorization: Bearer <JWT>`, signed with HS256.

| Claim | Value |
|---|---|
| `iss`, `aud` | `tomato`, `tomato-api` |
| `sub` | The account ID (UUID). It is also the rider, restaurant or customer ID used in paths and bodies |
| `role` | One of the four roles |
| `iat`, `exp` | Issue time, and 24 hours later (configurable) |

The server fixes the algorithm and ignores what the token claims about it. Signature, `iss`, `aud`, `exp`, `sub` and `role` must all be valid. There is no clock tolerance, because the same server issues and checks the token. A token holds no personal data.

**Trade-off:** checking a token needs no database query, so a token cannot be ended before it expires. Roles never change and there is no suspension, so 24 hours is acceptable. If suspension is needed later, a version number per user would solve it at the cost of one lookup per request.

## Errors

Every failure is `application/problem+json`:

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "The request is not valid.",
  "code": "VALIDATION_FAILED",
  "errors": [{"field": "location.lat", "message": "must be between -90 and 90"}]
}
```

`code` is stable and meant for programs. `errors` appears only for field errors. Later specifications add their own codes for 409 and 422.

| Status | `code` | When |
|---|---|---|
| 400 | `MALFORMED_REQUEST` | Broken JSON, wrong type, bad ID in the path |
| 400 | `VALIDATION_FAILED` | A field breaks a rule |
| 401 | `UNAUTHENTICATED` | Token missing, invalid or expired |
| 401 | `INVALID_CREDENTIALS` | Login failed; the same answer for an unknown user and a wrong password |
| 403 | `FORBIDDEN` | The caller may not use this endpoint |
| 404 | `NOT_FOUND` | Unknown route, or a resource the caller may not see |
| 405, 406, 413, 415 | `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`, `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE` | As named |
| 409 | `USERNAME_TAKEN` | The username exists |
| 500 | `INTERNAL_ERROR` | Unexpected failure; the cause is only in the log. Also a connection that breaks in the middle of a request, because nobody knows then whether the change was saved |
| 503 | `BUSY` | Nothing was changed, and the same request can succeed shortly: too many logins at once, a row that another request holds for more than 3 seconds (SPEC-0002), or no database connection within 3 seconds. Has `Retry-After` |

# Preconditions and validation

- Body at most 64 KB. Unknown fields are ignored.
- `username`: 3 to 64 characters from `a-z`, `0-9`, `.`, `_`, `-`; upper case is converted to lower case.
- `password`: 12 to 128 bytes when an account is created. At login only the upper limit applies.
- `capacity`: whole number from 1 to 10.
- Latitude from -90 to 90, longitude from -180 to 180, finite.

The application refuses to start when `TOMATO_JWT_SECRET` is missing or shorter than 32 bytes, or when only one of the two admin variables is set. No secret has a default value.

# Postconditions and state transitions

A created account can log in at once. The account and its rider, restaurant or customer row exist together or not at all.

# Invariants

DOM-0003 rule 4 (permitted roles). In addition:

1. A username belongs to at most one account.
2. A username and a password hash exist together or not at all. Accounts from the evaluation hook have neither, so they cannot log in with a password.
3. Capacity is from 1 to 10.

All three are database constraints. Validation only gives a better message.

# Failure and retry behaviour

- Login can be repeated freely. Earlier tokens stay valid.
- Repeating an account creation gives 409, so a retry never creates a second account.
- If anything goes wrong while access is checked, the request is refused.

# Transactions and concurrency

- Creating an account is one short transaction. The password is hashed before it starts.
- Two simultaneous creations with one username: the unique constraint lets one win, the other gets 409.
- Each password hash (Argon2id, 19 MiB, 2 passes) holds its memory while it runs. At most 2 run at once. Others wait up to 500 ms, then get 503. A burst of logins can therefore not exhaust the memory of a small server.

# Authorization and visibility

Every route needs a login unless it is listed above as open to anyone. The two later exceptions are the payment webhook, which is signed instead (SPEC-0006), and the evaluation hook when enabled (SPEC-0008).

A role check alone is not enough: "is a restaurant" does not mean "owns this order". Later endpoints follow these rules:

| Situation | Answer |
|---|---|
| The role may never use this endpoint | 403 |
| The path names a rider other than the caller | 403, without checking whether that rider exists |
| An order the caller may not see | 404, the same as an order that does not exist |
| An order the caller may see, but not change in this way | 403 |

| Resource | Customer | Restaurant | Rider | Admin |
|---|---|---|---|---|
| Order | Own | Own | While offered or assigned | All |
| Rider location | Only by tracking an own order | Only by tracking an own order | Own | All |
| Offers | No | No | Own | All |

The ownership condition is part of the SQL query that reads the order, so a missing check is visible in the code.

# Side effects and observability

Failed logins and refused tokens are logged with the reason, never with the token, the password or the username that was typed. There are no sessions and no cookies, so no protection against cross-site request forgery is needed.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Signed JWT, no lookup | Random token stored in the database | Can be ended at once | The brief asks for JWT; one more query on every request, including frequent location pings | Users must be suspended at once |
| 24 hours, one token | Token of 5 to 15 minutes with a refresh token | A stolen token is useful only briefly | The evaluation hook returns one token and has no refresh flow | Real users and a client application |
| HS256, one secret | RS256 or ES256 key pair | Others can check tokens without being able to issue them | The same application issues and checks | A second service must check tokens |
| Spring Security's resource server | Own filter that parses the JWT | Fewer layers to explain | Parsing and algorithm checks are easy to get wrong in security code | No reason expected |
| Two filter chains: open routes, everything else | One chain with exceptions | One place to read | In one chain, an expired token sent along with a login or webhook request is refused before the open route is reached | No reason expected |
| One list of public routes in the security configuration | Each module declares its own public routes | The evaluation route would live next to its code | No single place showed all open doors, which is the first thing a reviewer looks for | No reason expected |
| Role rules in one list in the security configuration | `@PreAuthorize` on each controller method | The rule sits next to the code | All rules readable in one place, controllers stay clean. The access matrix test covers the risk of forgetting one | The list becomes long |
| Account ID is also the rider or restaurant ID | A separate restaurant ID and staff table | Several logins per restaurant | Not required; one more join and one more check everywhere | Restaurants need staff accounts |
| One account table plus one table per role | One wide table with empty columns | No joins | Constraints such as "a rider has a capacity" could not be `NOT NULL` | No reason expected |
| Argon2id, 2 at a time | bcrypt | No extra library, little memory | Weaker against graphics cards, and it handles at most 72 bytes | The memory limit is a problem |
| 503 when too many logins run | Let logins queue | No refused login | Waiting requests would hold server threads during a burst | Logins get their own thread pool |
| 503 after 3 seconds without a database connection | The default of HikariCP: 30 seconds, then 500 | A few slow requests still succeed | During an outage every caller hangs for 30 seconds and then reads "our bug" (BENCH-0005) | Work that takes longer than a few seconds in the database |
| 503 after 3 seconds without a database connection | A larger pool | More requests at once | Does not help when the database is down, and a locked order only fills it a little later | The log shows waiting requests while no row is locked |
| `ON CONFLICT DO NOTHING`, then 409 | Look for the username first, then insert | Simple to read | Two requests can both find it free; the constraint would then surface as a 500 | No reason expected |
| A filter that counts the bytes of a request body | The size limit of the JSON reader | One line of configuration | It also limited JSON that we read ourselves, such as answers of other services; a test failed because of it | No reason expected |
| A filter that counts the bytes of a request body | Check the `Content-Length` header | Refuses before reading anything | A chunked request has no such header | No reason expected |
| Own `Problem` record | Spring's `ProblemDetail` | Ready-made | Filters write errors before Spring MVC runs, and extra fields sit in an untyped map. One record gives one shape and a documented schema | No reason expected |
| Documentation text in an interface per controller, shared responses added centrally | Annotations in the controllers | One file fewer | They would bury the few lines that matter | No reason expected |

# Acceptance tests

They run over HTTP against the full application on PostgreSQL 19, unless marked *unit*.

1. **Access matrix:** every endpoint against no token and each of the four roles. The test reads the registered routes and fails when an endpoint is missing from the matrix, so a new endpoint cannot be forgotten.
2. **Bad tokens:** changed payload, other key, `alg` set to `none`, expired, wrong `iss`, wrong `aud`, missing `exp`, unknown role, `sub` that is not a UUID, not a JWT at all. Each gives 401 `UNAUTHENTICATED`.
3. **Error shape:** 400, 401, 403, 404, 405, 409, 413, 415, 500 and 503 have the same fields and content type. The 500 answer contains no exception name, SQL or stack trace.
4. **Login:** correct password; wrong password and unknown user give the same body; the unknown user costs a password hash too; an account without a password cannot log in.
5. **Login limit:** two hashes are held open with a latch, a third login gets 503 with `Retry-After`, and works after the latch opens.
6. **Account creation:** each role; `ADMIN` refused; every validation rule at and just beyond its limit.
7. **Same username at the same moment:** a second connection holds an uncommitted account with that username, the request is seen waiting on it, the first commits, the request gets 409, and one account exists.
8. **All or nothing:** a failure while inserting the rider row leaves no account behind.
9. **Startup** (*unit*): refused with a missing or short secret, or with half of the admin settings. The admin is created once over two starts.
10. **Documentation and health:** `/docs` opens without a token and describes the bearer token. For every endpoint it lists exactly the possible answers, compared with a list written by hand; a new endpoint fails until it is added. 405, 406, 413, 415 and 500 are named once for all; health shows no details; other management endpoints are not reachable.
11. **No free connection:** all connections of the pool are taken. A request with a transaction and one without get 503 `BUSY` with `Retry-After` long before 30 seconds, and work again afterwards.

# Open questions

None for M1.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-23: the owner agreed to 24-hour tokens, a small password login, and 404 for an order the caller may not see. Full contract and test plan proposed. Not approved yet.
- 2026-12-23: contract and test plan approved by the owner.
- 2026-12-23: rejected alternatives added; the contract is unchanged.
- 2026-12-23: implemented.
- 2026-12-23: `BUSY` also covers a row that is locked for too long, approved with SPEC-0002.
- 2026-12-24: `BUSY` also covers a request that gets no database connection within 3 seconds, before that 500 after 30 seconds. Asked for by the owner after BENCH-0005; test 11 added.
- 2026-12-24: the API page lists all answers of each endpoint, such as 201 and 409; before, only the shared ones. Test 10 extended. The answers themselves are unchanged.
- 2026-12-24: a restaurant sees the position of the rider who has accepted one of its orders, by tracking that order. Before, the table said no. It helps with the handover, and SPEC-0005 already planned it. Changed by the owner with the approval of SPEC-0005. Offers stay hidden from restaurants.
- 2026-12-25: `/` leads to the API page like `/docs`, asked for by the owner. Before, it answered 401.
