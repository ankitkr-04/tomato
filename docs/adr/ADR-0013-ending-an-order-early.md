---
id: ADR-0013
title: Whoever causes an order to end early bears the loss
type: adr
status: approved
visibility: public
summary: Who may cancel an order at each status, who pays for it, what happens when a delivery fails, which options were rejected, and how to change the rules.
code: [src/main/java/com/indiaai/tomato/orders/CancellationRules.java, src/main/java/com/indiaai/tomato/orders/EndReason.java, src/main/resources/db/migration/V2__orders.sql]
tests: [src/test/java/com/indiaai/tomato/orders/CancellationRulesTests.java, src/test/java/com/indiaai/tomato/orders/OrderStatusTests.java]
related: [ADR-0005, ADR-0011, DOM-0001, DOM-0003, SPEC-0002, SPEC-0004, SPEC-0006, SPEC-0007, ADR-0016]
supersedes: [ADR-0012]
superseded_by: []
---

# Context

The brief asks for "cancellation rules" but does not say what they are. It also does not say who pays, or what happens when the customer does not answer the door. We have to choose, explain the choice, and be able to change it without touching the rest of the order code.

The brief fixes the path PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED. We may add to it but not change it.

# Decision

**Whoever causes the end of an order bears the loss.** The food is paid for from ACCEPTED on, so the question is whether the customer gets the money back.

| Status | Who may end it | New status | Money back? |
|---|---|---|---|
| PLACED | The order's customer, its restaurant, admin | CANCELLED | Nothing was paid |
| ACCEPTED | The order's customer | CANCELLED | No. The restaurant is cooking and keeps the payment |
| ACCEPTED | The order's restaurant | CANCELLED | Yes. The restaurant could not do its part |
| ACCEPTED | Admin | CANCELLED | Yes, unless the reason says that the customer caused it |
| READY | Admin | CANCELLED | Yes, unless the reason says that the customer caused it |
| PICKED_UP | The assigned rider, admin | DELIVERY_FAILED | Yes, unless the reason says that the customer caused it |

At READY a rider may be on the way and three parties are affected, so a neutral person decides. After pickup nothing is cancelled: the food is delivered, or the delivery fails.

**The reason** comes from a short list. Two reasons say that the customer caused it: `CHANGED_MIND` and `CUSTOMER_UNREACHABLE`. The others are `ITEM_UNAVAILABLE`, `NO_RIDER_FOUND`, `RIDER_PROBLEM` and `OTHER`. The system itself uses one more, `NOT_PAID` (ADR-0016). A request without a reason still works and is stored as `NOT_GIVEN`; a text that is not on the list counts as `OTHER`. A restaurant's cancellation always gives the money back, whatever reason it names, so it cannot shift the loss to the customer.

**Refunds are only marked.** The order gets `refund_due`. There is no refund call, because the payment provider in the brief is a mock without one. A payment that arrives after the cancellation is marked in the same way (SPEC-0006).

**The rules live in one Java class of the orders module, `CancellationRules`.** It answers who may cancel in a status, and whether a refund is due. It knows nothing about HTTP or SQL.

# Alternatives considered

## Which rules

| Option | Benefits | Why not chosen | Reconsider when |
|---|---|---|---|
| The customer may not cancel after payment (ADR-0012) | Simplest | The customer would have to call the restaurant. Without a refund the restaurant is protected anyway | No reason expected |
| The customer cancels at ACCEPTED and gets a refund | Friendliest for the customer | The restaurant would pay for food that nobody buys | No reason expected |
| A partial cancellation fee | Fairer than all or nothing | Amounts and percentages to define, calculate and explain; nothing in the brief asks for it | Real money is involved |
| Free cancellation for a short time after payment | Fair for a mistake noticed at once | The result depends on the clock as well as the status, so there are more cases and races | First candidate if customers complain |
| The customer or restaurant may cancel at READY | Fewer cases for the admin | The result would depend on whether a rider accepted a moment earlier | Admins are asked for this often |
| Refuse a cancellation without a reason | Complete data | The brief does not mention a reason, so its tests may send none | The API has only our own clients |

## When the customer does not answer

| Option | Benefits | Why not chosen | Reconsider when |
|---|---|---|---|
| Mark the order as DELIVERED | No new status | It is not true, and the support answers would repeat it to the customer | No reason expected |
| Allow CANCELLED after pickup | No new status | It hides that the food was cooked and lost, and mixes two different cases | A client cannot handle the new status |
| Leave the order at PICKED_UP | Nothing to build | It never ends, and the rider's slot stays taken for ever | No reason expected |
| Only an admin may report it | No false reports by riders | The rider stands at the door and must be free for the next order | Riders abuse it |

## Where the rules live

| Option | Benefits | Why not chosen | Reconsider when |
|---|---|---|---|
| Together with all other transitions | One file for everything | The rules most likely to change would sit among those that must not | No reason expected |
| Configuration file | Change without a new build | A typing mistake could let the wrong people cancel, and would be found only when the application runs. In Java the compiler and the tests find it first | Operators must change rules without developers |
| Database table | Change while running | The rules would no longer be reviewed and tested together with the code | Each city or restaurant needs its own rules |
| An interface with several implementations | Rules can be swapped | There is only one set of rules | A second set of rules exists |
| A rules engine | Very flexible | A large dependency for a few lines | No reason expected |

# Consequences

- One sentence explains every case, and the answer depends only on the status, the caller and the reason.
- **Changing who may cancel** in a status that already allows it, or who gets money back: `CancellationRules`, its test and this decision.
- **Allowing it in a new status:** also a database migration, because the database refuses pairs it does not know (SPEC-0002).

The price:

- DELIVERY_FAILED is not in the brief. It is reached only when someone asks for it, and the normal path is unchanged.
- A rider could wrongly claim that the customer did not answer. The event log holds who reported it and when, so an admin can check.
- A customer who pays by mistake gets nothing back, unless the restaurant or an admin cancels for them.
- What restaurants and riders are paid is outside this project.

Releasing the offer and the rider's slot belongs to SPEC-0004. It applies to DELIVERY_FAILED as well.

# Enforcement and verification

- Application: `CancellationRules`, asked while the order row is locked.
- Database: legal pairs, a reason exactly when an order ended early, and a refund mark only then (SPEC-0002).
- Tests: every status with every kind of caller and cancelling against READY at the same moment, in both orders (`OrderStatusTests`); the refund by status, caller and reason (`CancellationRulesTests`).

# Open questions

None.

# History

- 2026-12-23: approved by the owner, who asked for reasons, for a clear answer to who bears the loss, and for the case of a customer who does not answer. Replaces ADR-0012 before it was implemented.
- 2026-12-25: `NOT_PAID` added for orders that the system ends (ADR-0016). The rules are unchanged.
