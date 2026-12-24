---
id: ADR-0011
title: Keep undecided rules behind small replaceable policies
type: adr
status: proposed
visibility: public
summary: Rules likely to change each live in one place behind a narrow interface or configuration value, while the core invariants stay fixed.
code: [src/main/java/com/indiaai/tomato/orders/CancellationRules.java, src/main/java/com/indiaai/tomato/orders/OrderTransitions.java, src/main/java/com/indiaai/tomato/riders/LocationStore.java, src/main/java/com/indiaai/tomato/dispatch/DispatchProperties.java]
tests: [src/test/java/com/indiaai/tomato/orders/CancellationRulesTests.java, src/test/java/com/indiaai/tomato/riders/NearestRiderTests.java, src/test/java/com/indiaai/tomato/dispatch/DispatchPropertiesTests.java]
related: [ADR-0001, ADR-0002, ADR-0006, ADR-0008, DOM-0001, DOM-0002, DOM-0003, SPEC-0004, SPEC-0006, ADR-0013]
supersedes: []
superseded_by: []
---

# Context

Several rules are not fully defined by the brief and may change once the behaviour is reviewed: how a duplicate payment event is answered, who may cancel, when a rider may be asked again. The location store may change after benchmarks. Such a change should touch one class and its tests, not the whole system.

# Decision

We propose that each uncertain rule has exactly one home. Callers ask it a question and do not know the rule.

| May change | Its single home | First version |
|---|---|---|
| Answer to a duplicate or rejected payment event | `PaymentRules` in the payments module | A copy: 409. A repeat signed anew: 200 without effect (SPEC-0006) |
| Whether payment accepts the order | `PaymentRules` decides, `OrderPayments` in the orders module carries it out | Accepts it |
| Transitions and roles | One transition table in the orders module; the database repeats the legal pairs as a backstop (SPEC-0002) | DOM-0001 |
| Who may cancel, and who gets money back | `CancellationRules` in the orders module | ADR-0013 |
| Which riders may be offered an order | The rider query in the riders module | SPEC-0004, DOM-0002 rule 6 |
| Radius, offer time, wait before asking a rider again, retry delay and its growth | Settings under `tomato.dispatch` | SPEC-0004 |
| How the nearest rider is found and positions are stored | `LocationStore` in the riders module | PostgreSQL (ADR-0006, ADR-0014); Redis later as an option that is off by default (ADR-0002) |
| ETA formula | ETA calculator | Straight line and speed (SPEC-0005) |
| Model provider | Support wording interface | Template fallback (ADR-0009) |

**Not replaceable:** the invariants in DOM-0003. They stay in database constraints and transactions, and no policy can switch them off. A policy may choose *which* rider to try; reserving the slot always happens in PostgreSQL.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Decide everything now, write it inline | Least code | Later changes would spread across modules |
| Interface for every class | Everything looks swappable | Indirection without a reason; harder to read and explain |
| General rules engine | Changes without code | Far too much for a handful of rules |

# Consequences

- Changing one of these rules means changing one place, its tests and its document.
- An interface is added only for the rules in this table. A new one needs a reason.
- With a different location store, candidates would come from outside PostgreSQL and could be stale. The reservation would still re-check capacity.

# Enforcement and verification

- Tests per policy, separate from the concurrency tests, so a policy change does not touch the latter. `CancellationRulesTests` is one; the payment rules are few and tested over HTTP in `PaymentTests`; the others are planned with their features.
- Planned: the module boundary test from ADR-0001.

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-23: cancellation got its own home (ADR-0013).
- 2026-12-24: the payment rules got theirs.
- 2026-12-24: the location store exists.
- 2026-12-24: dispatch settings named, as proposed in SPEC-0004.
- 2026-12-24: the dispatch settings exist.
