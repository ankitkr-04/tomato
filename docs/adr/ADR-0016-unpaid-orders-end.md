---
id: ADR-0016
title: Orders that are never paid are cancelled after an hour
type: adr
status: approved
visibility: public
summary: Why an unpaid order ends by itself, why it is cancelled and not deleted, why after one hour, and what looking for such orders costs.
code: [src/main/java/com/indiaai/tomato/orders/UnpaidOrders.java, src/main/java/com/indiaai/tomato/orders/OrderRepository.java, src/main/resources/db/migration/V7__unpaid_orders.sql]
tests: [src/test/java/com/indiaai/tomato/orders/UnpaidOrdersTests.java, src/test/java/com/indiaai/tomato/payments/PaymentTests.java]
related: [BENCH-0010, ADR-0013, DOM-0001, DOM-0003, SPEC-0002, SPEC-0006, SPEC-0007]
supersedes: []
superseded_by: []
---

# Context

An order starts as PLACED and waits for its payment. Nothing limited that wait. The brief does not mention it. Three things went wrong with an order that nobody paid:

1. **A payment that arrived days later still started the kitchen.** The payment looked at the status, not at the age.
2. **Support talked about the forgotten order.** Without an order ID it means the unfinished order first, so a customer who has just eaten heard about the unpaid order of last week.
3. More than 1,000 of them would have hidden newer late orders from the operations team.

# Decision

An order that has waited longer than **one hour** for its payment is cancelled by the system, with the reason `NOT_PAID` and without a refund. The application looks for such orders once a minute.

- **Both times are settings:** `tomato.orders.unpaid-for` (0 switches it off) and `tomato.orders.unpaid-check-every`.
- **A payment that comes afterwards** is stored, the order stays cancelled and `refund_due` is set (SPEC-0006).
- **Only the system uses `NOT_PAID`.** A caller who sends it as a reason gets `OTHER`, like any other unknown text.
- **How:** one statement selects up to 100 orders with `FOR NO KEY UPDATE SKIP LOCKED`, cancels them and writes their events, and is repeated while it finds 100. An order that a payment holds at this moment is left alone. Only orders are locked, so the lock order of DOM-0003 stays as it is. Dispatch need not know: it starts at READY.

# What it costs

One search among a million finished orders takes 0.02 ms, because an index holds only the unpaid ones. It has 168 kB, and new orders are not measurably slower. Without the index one search takes 121 ms ([BENCH-0010](../benchmarks/BENCH-0010-looking-for-unpaid-orders.md)).

# Alternatives considered

| Option | What it does better | Why not chosen | Reconsider when |
|---|---|---|---|
| Leave them, and name it as a known limit | Nothing to build | Food is cooked for a payment of last week | No reason expected |
| Set the end when the order is created and refuse only the late payment | No background work | The order still looks open, to support and in the live view | No reason expected |
| Calculate "too old" at each reading | Exact to the second, no background work | Every query has to remember the rule. One that forgets it shows another truth | No reason expected |
| A job in the dispatch queue for each order | Exact, uses what exists | A row for every order, although nearly all are paid, and payment rules inside dispatch | Many different time limits for one order |
| Delete the order | A smaller table | A late payment would find no order, and the money would be lost without a trace. The `Idempotency-Key` would work again | Old orders are archived |
| `pg_cron` inside the database | Works while the application is down | Another extension, and a rule that Java and its tests do not see | No reason expected |
| A thread of our own, as for tracking | Full control when the application stops | `@Scheduled` is one line. A step that is interrupted is rolled back, and the next start repeats it | The work becomes long |
| 24 hours | Nobody who pays slowly is surprised | For a whole day a late payment would still start the kitchen | Orders for the next day exist |
| 15 minutes | As long as a payment page is usually open | A tester who pays by hand and slowly would lose the order | Real payment pages with their own limit |

# Consequences

- Every status of an order now ends, or somebody is responsible for ending it.
- An order ends up to a minute late. A payment within that minute is still accepted.
- **Price: one more thing runs in the background,** and one more word in the database. A version before this one does not know `NOT_PAID` and answers 500 for such an order, so going back needs one more step ([RUN-0004](../runbooks/RUN-0004-deployment.md)).

# Enforcement and verification

`UnpaidOrdersTests`: just before and after the hour, every other status, more than one batch, two servers at the same moment, a failure in the middle, switched off, and that the application really looks once a minute. `PaymentTests`: the payment holds the order first, and the cleanup holds it first, both forced. `SupportTests`: a forgotten order no longer hides the last delivery.

Planted mistakes were noticed: no age, waiting for a locked order instead of skipping it, no lock at all.

Tried with the real application and short times: the live view ended by itself, support named the cancellation, and the late payment was marked for a refund.

# Open questions

None.

# History

- 2026-12-25: asked by the owner, who doubted that anybody wants food ordered a day ago. Contract, one hour and test plan approved by the owner the same day, then implemented.
