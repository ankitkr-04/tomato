---
id: ADR-0012
title: Cancelling gets harder as more work is lost, and the rules live in one class
type: adr
status: deprecated
visibility: public
summary: Who may cancel an order at each status, why, which other rules were rejected, and how to change the rules later.
code: []
tests: []
related: [ADR-0011, DOM-0001, DOM-0003, SPEC-0002, SPEC-0004, SPEC-0006]
supersedes: []
superseded_by: [ADR-0013]
---

**Replaced by ADR-0013 on 2026-12-23, before it was implemented.** It did not say who bears the loss, and an order whose customer does not answer could never end.

# Context

The brief asks for "cancellation rules" but does not say what they are. We have to choose them, explain them, and be able to change them later without touching the rest of the order code.

Cancelling costs something different at each status. Before payment, nothing. After payment, the restaurant's food and a refund. Once the food is ready, also a rider's trip.

# Decision

**The later the order, the fewer people may cancel it.** Whoever would suffer the loss, or can judge it, decides. The binding table is in DOM-0001:

| Status | Who may cancel | Reason |
|---|---|---|
| PLACED | The order's customer, its restaurant, admin | Not paid, nothing cooked: nobody loses anything |
| ACCEPTED | The order's restaurant, admin | Paid and being cooked. The restaurant bears the loss, and only it knows that an ingredient has run out |
| READY | Admin | The food exists and a rider may be on the way. Three parties are affected, so a neutral one decides |
| PICKED_UP | Nobody | The food has left. It can only be delivered |
| DELIVERED, CANCELLED | Nobody | Final |

A rider never cancels an order. A rider who does not want it declines the offer, and the order goes to the next rider.

**The rules live in one Java class of the orders module, `CancellationRules`.** It answers one question: which roles may cancel an order in this status? It knows nothing about HTTP, SQL or the other transitions. The transition table asks it for every change to CANCELLED.

# Alternatives considered

## Which rules

| Option | Benefits | Why not chosen | Reconsider when |
|---|---|---|---|
| The customer may cancel until pickup | Friendliest for the customer, simplest to explain | The restaurant pays for food that nobody buys, and a rider may travel for nothing | Cancellation fees exist |
| Nobody may cancel after payment | No refunds, fewest cases | A restaurant that cannot cook the order would be stuck with it, and so would the customer | No reason expected |
| The customer may cancel for a short time after payment, for example 60 seconds | Fair for a mistake noticed at once | The result depends on the clock as well as the status, so there are more cases and races to test. The brief does not ask for it | First candidate if customers need more freedom |
| The customer asks, the restaurant agrees | Fair to both | A new status, a new endpoint, and a rule for when nobody answers | A real product with support staff |
| The restaurant may also cancel at READY while no rider has accepted | One case fewer for the admin | The answer would depend on a rider's accept a moment earlier, which is hard to explain to the restaurant | Admins are asked for this often |
| An admin may cancel after pickup | A way out if a rider disappears with the food | "Cancelled" would hide that the food was cooked and lost. That is a failed delivery and deserves its own status | Failed deliveries are added |

## Where the rules live

| Option | Benefits | Why not chosen | Reconsider when |
|---|---|---|---|
| Together with all other transitions | One file for everything | The rules most likely to change would sit among those that must not | No reason expected |
| Configuration file | Change without a new build | A typing mistake could let the wrong people cancel, and would be found only when the application runs. In Java the compiler and the tests find it first | Operators must change rules without developers |
| Database table | Change while running | The rules would no longer be reviewed and tested together with the code | Each city or restaurant needs its own rules |
| An interface with several implementations | Rules can be swapped | There is only one set of rules. A class can become an interface in minutes when a second one appears | A second set of rules exists |
| A rules engine | Very flexible | A large dependency for five lines | No reason expected |

# Consequences

- Easy to explain in one sentence, and the answer depends only on the status and the caller.
- **Changing who may cancel** in a status that already allows it: `CancellationRules`, its test, DOM-0001 and this decision.
- **Allowing it in a new status**, which can only be PICKED_UP: also a database migration, because the database refuses pairs it does not know (SPEC-0002). This is wanted: such a change also affects riders and dispatch.

The price:

- A customer who pays by mistake has to ask the restaurant or an admin.
- If a rider disappears after pickup, the order cannot be cancelled. An admin can only mark it as delivered.
- Admins have to handle every cancellation of ready food.

Not covered here: the refund for a paid order that is cancelled (DOM-0001, open question), and releasing the offer and the rider's slot (SPEC-0004).

# Enforcement and verification

- Application: `CancellationRules`, asked while the order row is locked, so the status cannot change in between.
- Database: the legal pairs of SPEC-0002 allow CANCELLED only from PLACED, ACCEPTED and READY.
- Planned tests: every status with every kind of caller, with the expected results written out; cancelling against READY at the same moment, in both orders (SPEC-0002, tests 8, 10 and 12).

# Open questions

None.

# History

- 2026-12-23: approved by the owner: the recommended rules, kept in their own Java file so that they can change later. Not implemented yet.
- 2026-12-23: replaced by ADR-0013 on the same day.
