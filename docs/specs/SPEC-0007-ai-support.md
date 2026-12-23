---
id: SPEC-0007
title: AI support and delay reasons (M7)
type: spec
status: draft
visibility: public
summary: Answer order questions from real data through tools, and classify delay reasons for operations. Stub.
code: []
tests: []
related: [ADR-0009, ADR-0013, DOM-0003, SPEC-0001, SPEC-0005]
supersedes: []
superseded_by: []
---

# Goal and scope

Answer "where is my order?" and "why is it late?" truthfully, and give operations a delay classification. Out of scope: actions such as cancelling, and general conversation.

# Contract

`POST /api/support/ask` with a question and, optionally, an order ID. Body and response fields are still to be defined. Proposed: the response includes the facts used, next to the text.

# Preconditions and validation

Authenticated caller, bounded question length. Without an order ID, use the caller's most recent active order (proposed).

# Postconditions and state transitions

None. Support never changes an order.

# Invariants

DOM-0003 rule 10.

# Failure and retry behaviour

Provider timeout, error or failed output check: the template answer, still with status 200.

# Transactions and concurrency

No database transaction is open during a model call. Concurrent model calls are limited.

# Authorization and visibility

Tools return only orders the caller may see. Delay classifications across orders are for admins.

# Side effects and observability

Why an order ended early is stored with it (ADR-0013), so the answer can name the reason and whether a refund is due.

The question and minimal order facts go to the model provider: no names, tokens or exact addresses. Count fallbacks.

# Acceptance tests

Planned: a stub model that invents a status; someone else's order; provider down; prompt injection in the question; each delay reason from fixed timestamps.

# Open questions

- Provider, delay categories, and the promised time that defines "late".

# History

- 2026-12-22: drafted. Not approved.
