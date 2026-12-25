---
id: ADR-0009
title: Code computes support facts, the model only words them
type: adr
status: proposed
visibility: public
summary: Support answers are built from tool output for the authenticated caller, checked against it, and replaced by a template if the check or provider fails.
code: []
tests: []
related: [ADR-0011, BENCH-0007, SPEC-0007, DOM-0003]
supersedes: []
superseded_by: []
---

# Context

Customers ask where an order is and why it is late. An answer must never invent a status, must not reveal other people's orders, and must still work when the model provider is down.

# Decision

We propose that code runs read-only tools, bound to the authenticated caller, and computes status, ETA and stage overruns. The model gets the result as one sheet of facts and only phrases it, normally in a single call. If a fact is missing, it may ask for one more tool, once. A check rejects any status or number that is not in the tool output, and a deterministic template answers instead. Delay reasons are classified by rules on timestamps, not by the model.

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
- The order ID in a question is untrusted input; authorization happens in the tool, not in the prompt.

# Enforcement and verification

- Planned: a stubbed model that states a wrong status is rejected and the template is used.
- Planned: a customer asking about someone else's order learns nothing about it.

# Open questions

None. Providers and models are settings (SPEC-0007), chosen by measurement (BENCH-0007).

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: the owner agreed that code runs the tools first and the model may ask for one more. Not approved yet.
- 2026-12-25: the owner chose Gemini first and OpenAI as the second, switched by a setting. Not approved yet.
