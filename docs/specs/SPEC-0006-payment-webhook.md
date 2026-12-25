---
id: SPEC-0006
title: Payment webhook (M6)
type: spec
status: approved
visibility: public
summary: Verify signed payment events, apply each payment once, and accept an order only after it is paid.
code: [src/main/java/com/indiaai/tomato/payments, src/main/java/com/indiaai/tomato/orders/OrderPayments.java, src/main/resources/db/migration/V3__payments.sql, src/main/resources/application.yaml]
tests: [src/test/java/com/indiaai/tomato/payments, src/test/java/com/indiaai/tomato/AccessMatrixTests.java]
related: [ADR-0003, ADR-0011, ADR-0013, ADR-0008, DOM-0001, DOM-0003, SPEC-0001, SPEC-0002, ADR-0016]
supersedes: []
superseded_by: []
---

# Goal and scope

A genuine payment accepts its order exactly once. Forged, old and repeated events change nothing.

In scope: the webhook, the record of payments, the mark for a refund that is due when the order was cancelled first.

Out of scope: paying refunds out, failed payments, real providers, asking the provider for missed events.

# Contract

`POST /api/payments/webhook`, fixed by the brief:

- Body: `{"id", "type": "payment.succeeded", "data": {"order_id", "amount"}}`
- Header: `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`

Success is always 200 with `{"result": "..."}`:

| `result` | When | Effect |
|---|---|---|
| `ACCEPTED` | First payment of a PLACED order | Payment stored, order becomes ACCEPTED |
| `REFUND_DUE` | First payment of an order that was cancelled before it was paid | Payment stored, order stays CANCELLED and gets `refund_due` (ADR-0013) |
| `DUPLICATE` | An event that is stored already, signed anew by the provider | None |
| `ALREADY_PAID` | Another event for an order that is paid | Event stored, order unchanged |
| `IGNORED` | A genuine event of another type | None |

The brief does not define an answer. Codes 2xx tell a provider to stop repeating; the text explains to a person what happened.

## Refusals

| Status | `code` | When |
|---|---|---|
| 401 | `INVALID_SIGNATURE` | Header missing or malformed, signature wrong, or time more than 300 seconds away from now |
| 400 | `MALFORMED_REQUEST`, `VALIDATION_FAILED` | Genuine, but not the JSON described above |
| 404 | `NOT_FOUND` | Genuine, but the order does not exist |
| 409 | `EVENT_REPLAYED` | A copy of the stored request: same event, same signature |
| 409 | `EVENT_ID_REUSED` | The event is stored for another order |
| 422 | `AMOUNT_MISMATCH` | Genuine, but the amount is not the total of the order |
| 503 | `BUSY` | The order was locked, or no database connection was free, for more than 3 seconds (SPEC-0001, SPEC-0002) |

A refused event stores nothing and changes nothing. All causes of 401 look the same from outside; the log names the cause.

# Preconditions and validation

In this order. Nothing in the body is read before the signature is right.

1. **Header:** comma-separated `name=value` parts, split at the first `=`. Exactly one `t`, digits only. One to five `v1`, each 64 hex characters. Unknown names are ignored.
2. **Signature:** HMAC-SHA256 over the received bytes `<t>.<raw body>`. One matching `v1` is enough. Compared in constant time.
3. **Time:** `t` at most 300 seconds in the past **or in the future**.
4. **Body:** `id` with 1 to 200 characters and no control characters, `type`, and for `payment.succeeded` also `data.order_id` and `data.amount`. Unknown fields are ignored.
5. **Order:** exists, and `amount` equals its `total` as a number (`250` equals `250.00`), in the same unit as the total.

## Repeated events

A provider that got no answer sends the event again with the current time, so with a new signature. It must hear 200, or it repeats for days. Someone who recorded a request can only send the old signature again. The signature therefore tells the two apart, and the application stores the one of each event.

That a provider signs each attempt anew is not our invention: Stripe, whose header looks the same, [writes that a retry gets a new signature and a new time](https://docs.stripe.com/webhooks#replay-attacks). The brief does not say how its provider behaves.

**Price:** a provider that repeats the very same bytes and signature, or signs twice within one second, gets 409 although it is honest. Nothing is lost, because the event was applied. The stored signature is the one of the first request; a copy of a later repeat is answered as `DUPLICATE`, also without effect.

The secret comes from `TOMATO_PAYMENT_WEBHOOK_SECRET`. The application does not start without it, because an empty secret would let everyone sign.

# Postconditions and state transitions

- `ACCEPTED`: payment, status and order event are stored together, before the answer is sent. The order event names no user.
- An order never leaves CANCELLED because of a payment.
- Every order has at most one payment that counts.

# Invariants

DOM-0003 rules 4, 6 and 7. DOM-0001 rule 5.

# Failure and retry behaviour

| Situation | Result |
|---|---|
| The provider repeats an event with a fresh signature | 200 `DUPLICATE` |
| Someone sends a recorded request again after 300 seconds | 401 |
| Someone sends a recorded request again within 300 seconds | 409 `EVENT_REPLAYED`, no effect |
| The database fails half-way | 500, nothing stored, the same event works later |
| The answer is lost | The provider repeats with a fresh signature, 200 `DUPLICATE` |

# Transactions and concurrency

One transaction, after the signature check:

1. Lock the order (`FOR NO KEY UPDATE`). No row: 404. Compare the amount: 422.
2. Decide: paid before, PLACED or cancelled.
3. Insert the event with its result, `ON CONFLICT (event_id) DO SELECT`. If it exists already, compare order and signature: 409 or `DUPLICATE`, and nothing else happens.
4. Change the order: accept it, or mark the refund.

The order is locked first, as in every other flow (DOM-0003 rule 7), so a payment and a cancellation of the same order run one after the other.

- **Payment first, then the customer cancels:** ACCEPTED, then CANCELLED without a refund, as for every cancellation after payment.
- **Cancellation first, then the payment:** CANCELLED with a refund due.

## Table

`payment_events`: event ID (primary key), order, amount, result, signature, time received. A partial unique index allows one row per order with `ACCEPTED` or `REFUND_DUE`.

# Authorization and visibility

The signature replaces the token. The route is in the list of public routes and ignores an `Authorization` header (SPEC-0001).

# Side effects and observability

One log line per event with its ID, order and result, or the cause of the refusal. Never the secret, the signature or the body. Duplicates are normal and not a warning; a copy or a reused ID is one.

# Alternatives rejected

| Choice made | Rejected option | What it does better | Why it lost here | Reconsider when |
|---|---|---|---|---|
| Copies 409, newly signed repeats 200 | 200 for both | One rule, no stored signature | A replayed request would look accepted, although replays are to be rejected | A provider repeats without signing anew |
| Copies 409, newly signed repeats 200 | 409 for both | One rule, and "rejected" is always visible | Providers repeat on every error, so an event that has worked would come back for days | No reason expected |
| Signature stored as hex text | As bytes | Half the size | Readable in a query, and Java compares text by value but arrays by identity | Millions of events a day |
| Compare signatures | Store the time `t` and compare that | A readable column | Two different events could share a second; the signature covers time and body at once | No reason expected |
| 409 when an ID comes back for another order | 200 `DUPLICATE` | One rule for all known IDs | The answer would hide a payment that was never applied | No reason expected |
| 200 for a second payment of a paid order | 409 | Shows the problem to the sender | The sender cannot solve it by repeating. The stored event shows it to us | Refunds are really paid |
| 401 for a bad signature | 400 | Used by some providers | The signature takes the place of the login, and a failed login is 401 everywhere else | No reason expected |
| One answer for all causes of 401 | Name the cause | Easier for an honest sender | Tells an attacker which part was right. The log has the cause | No reason expected |
| Time limit in both directions | Only refuse old events | One comparison | An event dated in the future could be replayed until that date | No reason expected |
| Time and event ID | Only one of them | Simpler | Time alone allows replays for 300 seconds; the ID alone does not notice an old recorded request for an event that never arrived | No reason expected |
| One table with a result per event | Tables for events and for payments | Closer to accounting | With one kind of event each payment is one event. Two tables would hold the same row twice | Refunds or partial payments |
| Lock the order, then insert the event | Insert the event first | A duplicate ends without touching the order | The insert may have to wait for another transaction, and the lock order would differ from the other flows | No reason expected |
| Refuse to start without a secret | Refuse every event until it is set | The rest of the system works | A forgotten setting would be noticed only when no order is accepted | No reason expected |
| Refuse a wrong amount | Accept and mark the difference | No payment is lost | The brief asks to accept only after payment succeeded; partial payments need rules that nobody asked for | Partial payments exist |
| Wrong amounts are not stored | Store them for an investigation | A record in the database | The log has the ID and the order, and a corrected event may use the same ID | A person works through failed payments |

ADR-0008 explains why the event is processed at once and not by a worker, and why the raw bytes are verified.

# Acceptance tests

Over HTTP on PostgreSQL 19, unless marked *unit*.

1. **Signature** (*unit*, fixed clock): a signature calculated outside the application; `t` at 300 and 301 seconds in both directions; every malformed header; two `t`; several `v1` with one right; unknown names; capital hex letters; changed body, time and secret.
2. **Valid payment:** 200 `ACCEPTED`, order ACCEPTED, one payment, one order event without a user. The restaurant can then set READY.
3. **Forged:** no header, wrong secret, body changed by one space, old and future time: 401 `INVALID_SIGNATURE`, nothing stored, the order stays PLACED.
4. **Raw body:** a body with unusual spacing, field order and escapes is accepted when its bytes are signed.
5. **Repeats:** the same event signed anew: 200 `DUPLICATE`; the very same request: 409 `EVENT_REPLAYED`. Still one payment and one order event, and the signature is not in the answer.
6. **Same event in parallel, forced:** the first request is held before it commits, the second is seen waiting for the order. One `ACCEPTED`; the second is a `DUPLICATE` when signed anew and `EVENT_REPLAYED` when copied.
7. **Two events for one order,** in sequence and forced in parallel: one `ACCEPTED`, one `ALREADY_PAID`.
8. **One event ID for two orders, forced in parallel:** one order is accepted, the other request gets 409 `EVENT_ID_REUSED` and its order stays PLACED.
9. **Payment against cancellation, forced, both orders:** results as described above.
10. **Cancelled order:** 200 `REFUND_DUE`, still CANCELLED, `refund_due` is true.
11. **Refusals after the signature:** wrong amount by 0.01, unknown order, missing fields, broken JSON; nothing stored, and a corrected event with the same ID works.
12. **Another type:** 200 `IGNORED`, nothing stored, whatever its data looks like.
13. **All or nothing:** a failure while the order event is written leaves no payment, and the repeated event succeeds.
14. **Database backstop** (*SQL*): a second counting payment for one order is refused.
15. **Startup** (*unit*): no secret, no start.
16. **Access:** the route needs no token and ignores a broken one; an admin token does not replace the signature.
17. **Content type:** any or none; only the bytes count.

# Open questions

None.

# History

- 2026-12-22: drafted. Not approved.
- 2026-12-23: full contract, rejected alternatives and test plan proposed. Not approved yet.
- 2026-12-24: answer to repeated events changed: a copy and a reused ID get 409, a newly signed repeat gets 200. Not approved yet.
- 2026-12-24: a first implementation exists for review. Test 17 added.
- 2026-12-24: approved by the owner with the implementation.
- 2026-12-25: orders that are not paid within an hour are cancelled now (ADR-0016), so a payment that comes later gets `REFUND_DUE`. The contract is unchanged.
- 2026-12-25: source added for providers that sign each attempt anew. The contract is unchanged.
