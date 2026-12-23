---
id: SPEC-0002
title: "Orders: creation, status and reading (M2)"
type: spec
status: proposed
visibility: public
summary: Idempotent order creation, status changes by permitted callers, the order JSON, and an event for every change.
code: []
tests: []
related: [ADR-0003, ADR-0011, ADR-0012, DOM-0001, DOM-0003, SPEC-0001, SPEC-0004, SPEC-0005, SPEC-0006]
supersedes: []
superseded_by: []
---

# Goal and scope

A customer creates an order exactly once, even when the request is repeated. Permitted callers move it through legal statuses, and nobody can move it any other way.

In scope: creating, reading and moving an order, the event log, the internal step that a successful payment will call.

Out of scope: menus and prices, editing an order, lists of orders, refunds. The payment webhook is SPEC-0006. The dispatch job and the release of offers and rider slots are added with SPEC-0004; until then READY only changes the status.

# Contract

All answers use the error format and the 403/404 rules of SPEC-0001.

| Endpoint | Caller | Success |
|---|---|---|
| `POST /api/orders` | Customer | 201 for a new order, 200 for a repeated request |
| `GET /api/orders/{id}` | Anyone who may see the order | 200 |
| `POST /api/orders/{id}/status` | Anyone who may see the order; DOM-0001 decides which change | 200 |

All three return the order in its current state:

```json
{
  "id": "0199...", "status": "PLACED", "total": 250.00,
  "customer_id": "0199...", "restaurant_id": "0199...", "rider_id": null,
  "location": {"lat": 12.97, "lng": 77.59},
  "created_at": "2026-12-24T10:00:00Z", "updated_at": "2026-12-24T10:00:00Z"
}
```

`rider_id` is always present and is `null` until a rider has accepted. `location` is where the order is delivered.

## Create

Header `Idempotency-Key`: 1 to 200 visible ASCII characters, chosen by the client, new for each intended order.

| Field | Required | Rule |
|---|---|---|
| `restaurant_id` | Yes | An existing restaurant |
| `total` | No | Greater than 0, at most 100000, at most 2 decimals. Default 100.00 (configurable) |
| `location` | No | `{"lat", "lng"}`. Also accepted as top-level `lat` and `lng`; `location` wins. Default: the customer's stored position |
| Anything else, such as `items` | No | Kept with the order, not interpreted |

The brief does not define this body, so it is lenient: only the restaurant cannot be guessed. The price comes from the client because there are no menus. A real shop would calculate it from its own prices.

## Change the status

Body: `{"status": "READY"}`. DOM-0001 lists the legal changes and who may make them.

## Error codes added

| Status | `code` | When |
|---|---|---|
| 409 | `ILLEGAL_TRANSITION` | The order cannot go from its current status to this one |
| 409 | `ORDER_NOT_PAID` | ACCEPTED was requested for a PLACED order. Only a verified payment does that |
| 422 | `IDEMPOTENCY_KEY_REUSED` | The key belongs to an order that was requested with a different body |
| 503 | `BUSY` | Another transaction held the order for more than 3 seconds. Has `Retry-After` |

`BUSY` exists already, for logins. Its text becomes general.

# Preconditions and validation

- Missing, empty, too long or unprintable key: 400 `VALIDATION_FAILED`, field `Idempotency-Key`.
- Unknown restaurant: 400 `VALIDATION_FAILED`, field `restaurant_id`.
- Only one of `lat` and `lng`, or no location in the request and none stored for the customer: 400 `VALIDATION_FAILED`.
- Unknown status, an ID that is not a UUID, or JSON that PostgreSQL cannot store (a null character, a number beyond its range): 400 `MALFORMED_REQUEST`.

# Postconditions and state transitions

- A new order is PLACED, has no rider, and has one event.
- Every status change writes the status and one event, or neither. A repeated request writes nothing.
- The answer to a repeated creation is the order as it is now, not as it was at first.

# Invariants

DOM-0001 rules 1 to 5. DOM-0003 rules 4, 5 and 7.

# Failure and retry behaviour

| Situation | Result |
|---|---|
| Same customer, same key, same body | 200 with the existing order |
| Same customer, same key, different body | 422, nothing changes |
| Another customer uses the same key | A separate order |
| The first request failed or was rolled back | The key is still free, the retry creates the order |
| The client got no answer | It repeats the request with the same key |
| Asking for the status the order already has | 200 without an event, for a caller who may set that status |

Bodies are compared as JSON values: order of fields, spacing and `250` against `250.00` make no difference. Unknown fields count. A key stays valid as long as its order exists.

# Transactions and concurrency

**Create** is one transaction:

1. `INSERT INTO orders ... ON CONFLICT (customer_id, idempotency_key) DO SELECT ... RETURNING` the order, whether it is new, and whether the stored body is equal.
2. If it is new, insert its first event.

A parallel request with the same key waits in step 1 until the first transaction ends. Then it gets that order, or creates its own if the first one was rolled back.

**Change** is one transaction:

1. Read the order with `FOR NO KEY UPDATE`, with the visibility rule in the same query. No row: 404.
2. Decide with the transition table. For CANCELLED it asks the cancellation rules, which have their own class (ADR-0012).
3. `UPDATE ... WHERE id = ? AND status = <status read in step 1>`, then insert the event.

The lock comes first because later steps also lock an offer and a rider, always after the order (DOM-0003 rule 7). It also makes the event numbers of one order follow the order of its changes, which tracking relies on.

Connections use `lock_timeout = 3s`, so a blocked request ends with 503 and does not hold a server thread for an unlimited time.

## Tables

- `orders`: ID (`uuidv7()`), customer, restaurant, rider, status, total `numeric(10,2)`, position, idempotency key, request body as `jsonb`, two timestamps. Unique (customer, key).
- `order_transitions`: the legal pairs. A trigger on `orders` refuses every other change of `status`, and every new order that is not PLACED.
- `order_events`: number, order, from, to, who (empty for the system), time.

# Authorization and visibility

| Caller | May see |
|---|---|
| Customer | Own orders |
| Restaurant | Orders placed with it |
| Rider | Orders assigned to them. Offered orders follow with SPEC-0004 |
| Admin | All |

An order the caller may not see answers 404, the same as one that does not exist. An order the caller may see but not change this way answers 403. Whether the change is legal is checked before the role, so an illegal change is 409 for everyone who sees the order.

# Side effects and observability

`order_events` is the source for tracking (SPEC-0005) and for explaining delays (SPEC-0007). The stored request may contain personal data, so it is never logged and never returned.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Key in a column of the order, unique per customer | A separate table with keys and stored answers | Works for every endpoint, keys can expire | One more table, one more state ("in progress") and a cleanup job, for a single endpoint | A second endpoint needs keys |
| Key valid as long as the order | Valid for 24 hours | Less to keep | A late retry would create a second order | Old orders are archived |
| Compare the stored body as `jsonb` | A hash of the raw bytes | 32 bytes, no personal data stored | A client that writes its JSON differently on retry gets 422, and unknown fields such as `items` would be lost | Bodies become large, or must not be kept |
| Compare the whole body | Compare only the fields we know | Simpler | A changed `items` list would silently return the old order | No reason expected |
| `ON CONFLICT DO SELECT` | `DO NOTHING`, then a second query | Works before PostgreSQL 19 | Two statements for one question | Another database version |
| `ON CONFLICT DO SELECT` | Look for the key first, then insert | Easy to read | Two parallel requests both find nothing | No reason expected |
| 200 for a repeated creation | 201 again | The retry looks exactly like the first answer | 201 claims that something was created; the difference helps clients and tests | A client insists on 201 |
| 400 when the key is missing | Create the order without a key | No failure for careless clients | A retry would create a second order, silently | No reason expected |
| Default total when it is missing | 400 | No invented price | The brief does not name the field, so a test that omits it would fail everything after it | Menus exist |
| 200 for the current status | 409 | Stricter, one rule less | A rider with a bad connection repeats "picked up" and would see an error although it worked | No reason expected |
| Lock the order, then decide | Only a conditional update | One statement, shorter lock | Cannot say why nothing matched (404, 403 or 409), and later flows need the lock anyway | No reason expected |
| Legal pairs also in the database, checked by a trigger | Only in Java | One place to change | Dispatch and payments will write orders too; one wrong statement would break the main rule | No reason expected |
| Roles only in Java | Roles in the database as well | Everything in one place | The database does not know the caller | No reason expected |
| PostgreSQL `text` with a check | `enum` type | Smaller, typed | Values cannot be removed, and adding one is a special migration | No reason expected |

**The price of the trigger:** a new transition changes a migration and the Java table. A test compares the two, so they cannot drift apart.

# Acceptance tests

All planned. Over HTTP on PostgreSQL 19, unless marked *SQL*.

1. **Create:** full body, only `restaurant_id`, flat `lat` and `lng`, unknown fields. The answer has every documented field, and one event exists.
2. **Validation:** every rule at and just beyond its limit, including the key, a null character and a huge number.
3. **Repeat:** same body, reordered body, `250` against `250.00`: 200 with the same ID, one order, one event. After a status change, the repeat shows the new status.
4. **Changed body:** a known field and an unknown field: 422, order unchanged.
5. **Same key, two customers:** two orders.
6. **Same key in parallel, forced:** a second connection holds an uncommitted order with that key; the request is seen waiting on it. (a) The first commits: 200 with that ID. (b) The first commits with another body: 422. (c) The first rolls back: 201. Each time one order exists.
7. **Same key in parallel, free running:** 8 requests released together: one 201, seven 200, one ID.
8. **Transition matrix:** every pair of the 6 statuses, for the order's customer, restaurant and rider, for another customer, restaurant and rider, and for an admin. Expected results are written out in the test, not calculated from the code. After each refusal status and events are unchanged.
9. **Payment step:** moves PLACED to ACCEPTED with an event that names no user; does nothing to an order that is not PLACED.
10. **Two changes in parallel, forced:** cancel and READY from ACCEPTED. The first holds the lock, the second is seen waiting, the first commits, the second gets 409. Run in both orders. The same change twice gives 200 twice and one event.
11. **All or nothing:** a failure while the event is inserted leaves the status unchanged, and leaves no order behind on creation.
12. **Database backstop** (*SQL*): direct updates for every illegal pair, a new order that is not PLACED, and PICKED_UP without a rider all fail. The pairs in the database equal those in Java, cancellation included.
13. **Blocked order:** a lock held longer than the limit gives 503 with `Retry-After`. The test uses a shorter limit.
14. **Access matrix:** the three endpoints join the matrix of SPEC-0001.

A test fails if a wait it needs is never seen, so a race that did not happen cannot pass.

# Open questions

None beyond the choices that wait for approval here and in DOM-0001.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-23: full contract, rejected alternatives and test plan proposed. Not approved yet.
- 2026-12-23: cancellation rules moved to their own class and approved separately (ADR-0012). The rest still waits for approval.
