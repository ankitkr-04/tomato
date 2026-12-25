---
id: ADR-0009
title: Code computes support facts, the model only words them
type: adr
status: approved
visibility: public
summary: Support answers are built from tool output for the authenticated caller, checked against it, and replaced by a template if the check or provider fails and the template is switched on.
code: [src/main/java/com/indiaai/tomato/support/AnswerWriter.java, src/main/java/com/indiaai/tomato/support/AnswerCheck.java, src/main/java/com/indiaai/tomato/support/FactReader.java]
tests: [src/test/java/com/indiaai/tomato/support/SupportTests.java, src/test/java/com/indiaai/tomato/support/AnswerCheckTests.java]
related: [ADR-0011, BENCH-0007, SPEC-0007, DOM-0003]
supersedes: []
superseded_by: []
---

# Context

Customers ask where an order is and why it is late. An answer must never invent a status, must not reveal other people's orders, and must still work when the model provider is down.

# Decision

Code runs read-only tools, bound to the authenticated caller, and computes status, ETA and stage overruns. The model gets the result as one sheet of facts and only phrases it, normally in a single call. If a fact is missing, it may ask for one more tool, once. A check rejects any status or number that is not in the tool output, and a deterministic template answers instead. Delay reasons are classified by rules on timestamps, not by the model.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Free-form model answer with context in the prompt | Least code | Nothing prevents an invented status |
| The model chooses every tool itself, in a loop | Covers questions nobody planned for | Each turn adds waiting time and cost; one extra tool call covers the rare case |
| Templates only | Fully deterministic | The brief asks for answers through tool calls |
| Model classifies delays | Flexible | Not reproducible, hard to test |

# Consequences

- Facts are testable without a model.
- For the usual questions the code calls the tools, not the model. The response names the facts used, so this is visible.
- A strict check sometimes replaces a correct but unusual phrasing with the template.
- **Price:** the check compares words, not meaning, so a false sentence in unusual words can still pass (examples in SPEC-0007). Only fixed sentences would rule that out, and the brief asks for more than that. The status and the facts beside the text always come from the database.
- The order ID in a question is untrusted input; authorization happens in the tool, not in the prompt.

# Enforcement and verification

- A provider in the tests that states a wrong status, time, amount or cause is rejected and the template is used (`SupportTests`, `AnswerCheckTests`).
- A customer asking about someone else's order gets 404, and no model is asked (`SupportTests`).

# Open questions

None. Providers and models are settings (SPEC-0007), chosen by measurement (BENCH-0007).

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: the owner agreed that code runs the tools first and the model may ask for one more. Not approved yet.
- 2026-12-25: the owner chose Gemini first and OpenAI as the second, switched by a setting. Not approved yet.
- 2026-12-25: approved by the owner together with SPEC-0007. The template is the last step only when the list of providers ends with `none`.
- 2026-12-25: the limit of the check added to the consequences. The decision is unchanged.
