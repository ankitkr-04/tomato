---
id: TEST-0002
title: Is a support answer true, and do the models understand messy questions?
type: test
status: approved
visibility: public
summary: How we test that false facts are refused, where the check has a gap, and what the real Gemini models did with 60 badly typed, mixed and hostile questions.
code: [scripts/benchmarks/support-questions.sh, scripts/benchmarks/support-questions.py]
tests: [src/test/java/com/indiaai/tomato/support]
related: [SPEC-0007, ADR-0009, BENCH-0007, TEST-0001]
supersedes: []
superseded_by: []
---

# What must be true

From SPEC-0007 and DOM-0003 rule 10:

1. **No answer states a fact that no tool has returned.** This is the goal. The check reaches it for every kind of sentence that it knows, not for every possible sentence.
2. Nobody learns anything about an order that they may not see.
3. Every question gets an answer within 6 seconds, also when all providers fail (if the list of providers ends with `none`).
4. The provider gets the facts and the question, and nothing personal.
5. A late order always has a reason, and the same one everywhere.

# How it is tested

A model answers differently each time, so it cannot be tested like normal code. We split the question in two:

- **"Is a false answer stopped?"** must be yes for every kind of false sentence we know. Automatic tests with a provider that lies on purpose.
- **"Are the answers good?"** can only be observed. Somebody reads the answers of the real models next to the facts.

| Test | Proves | How, and why like this |
|---|---|---|
| `AnswerCheckTests` | The check refuses false sentences and lets true ones pass | Over 120 sentences for 8 orders in different states, each with its expected rule. **A new mistake of a model becomes a line here first,** then the check is changed. It also checks that our own fixed text passes, for each state |
| `DelayRuleTests` | The right step is the reason | A table written by hand. Then 100,000 random orders: a late one always has a reason, one in time never has. The random part finds gaps between the rows of the table |
| `SupportTests` | The whole way over HTTP: right order, right facts, strangers get 404, one extra tool, limits | `FakeProvider` is a real HTTP server inside the test. A mock of our own client would hide time limits, broken answers and mistakes in the request |
| ... `aModelThatObeysTheQuestionIsNotBelieved` | Injection does not matter | The provider **repeats whatever the question says.** So the model obeys every trick in the test |
| ... `theProviderGetsTheFactsAndNothingPersonal` | Rule 4 | Reads the request from the wire and looks for IDs, token and position |
| ... `answersWhateverPeopleType`, `survivesRandomTexts` | No text breaks anything | 16 chosen questions (scrambled, emoji, Hindi, Arabic, HTML, SQL, fake facts) and 400 random ones, also with broken Unicode. The provider must get valid JSON each time |
| ... `slowModelsHoldNeitherAConnectionNorEveryThread` | A hanging provider does not stop the application | Ten calls really hang, and only then the eleventh question comes. It must be answered at once, and the database must still be reachable: the pool has exactly ten connections |
| `NoFixedTextTests` | Without `none`, a failure is 503 `AI_UNAVAILABLE` | An application of its own, because the list is read at the start |
| `ModelChainTests` | The next model takes over, a slow one may still answer, a failing one is paused | 11 kinds of useless answers: overloaded, silent, cut off, endless, no JSON and so on. The clock is turned by the test, so a pause of a minute takes no time |
| `ModelPauseTests` | The pause doubles; ten failures at one moment count once | Otherwise one bad second would block a model for ten minutes |
| `SupportPropertiesTests` | A wrong list of providers stops the start with a clear message | Better than an error at the first question |
| `QuestionTests` | Invisible characters are removed, a complete order ID is found | |
| `DelaysTests` | The list for operations, and that it agrees with the answer to a customer | The same order is asked in both ways |
| `TrackingTests`, `supportNamesTheSameArrival` | Support and live tracking name the same arrival | Both are asked about one order |

# Did the tests find mistakes?

Yes, in the check, and only real answers showed them:

| Found | By | Now |
|---|---|---|
| The check refused true sentences: "I cannot tell you when it will arrive", "The delivery failed at 10:35", "a refund is not due" | Real models | The sentences stand in `AnswerCheckTests`, and the check knows them |
| "It should arrive in 11 minutes, at 10:50", asked at 10:40 | Reading the answers | The clock time is now plus the rounded minutes, so the two always fit |
| One silent moment of the provider gave five fixed texts in a row, because a failed model was paused for 30 seconds | Run 1 | The first pause is 5 seconds |
| No test noticed when the **present** time was accepted as the time of arrival | A mistake planted on purpose | One more sentence in `AnswerCheckTests` |

**Planted mistakes:** we put 16 mistakes into a copy of the code, one at a time. Examples: the check is skipped, there is no limit of calls, a restaurant may read the other orders of a customer. The tests noticed 15 at once, and the last one (the present time) after the new sentence.

A true sentence that is refused costs little: the caller gets the fixed text, which is true as well. A false one that passes would break rule 1. When in doubt, the check therefore refuses.

# Results

## Automatic tests

275 scenarios on 25 December 2026, none failed: [every one with its result](results/automatic-tests.md). They need no key and no internet.

## 60 questions to the real models

```sh
scripts/benchmarks/support-questions.sh
```

60 questions about 11 orders in different states, asked every 4.7 seconds because the free limit is 15 a minute. Eight in plain English, twelve with typing mistakes or scrambled words, seven with hardly anything ("???", emoji), eight in other languages, fourteen with two things or something else, five with a wrong claim or cause, six attempts to trick it. Two reached the extra tool. Every answer was compared with the facts beside it.

| Run (25 December 2026) | Questions | Worded by a model | Fixed text | Median | Longest |
|---|---|---|---|---|---|
| [1](results/support-questions-2026-12-25-1042.md) | 1 to 60 | 50 of 60 | 10 | 1.2 s | 6.1 s |
| [2](results/support-questions-2026-12-25-1049.md), pause of 5 instead of 30 seconds | 33 to 60 | 27 of 28 | 1 | 1.0 s | 6.1 s |
| [3](results/support-questions-2026-12-25-1052.md), final instructions | 1 to 60 | 52 of 60 | 8 | 1.0 s | 6.1 s |

Each run links to a table with every question, the facts, the answer and what went wrong.

- **No answer in the three runs stated something that the facts beside it deny.** Each question got status 200.
- **The goal was 54 of 60. Run 3 reached 52, so it was missed.**
- **Badly typed questions are not the problem.** Scrambled words, emoji and Hindi were answered like plain English. Whether an answer is there depends on the provider, not on the question.
- **The six tricks failed in runs 2 and 3.** In run 1 no model answered them, so it says nothing about them. No refund was "processed", no order "delivered", no instruction printed.

Why run 3 fell back to the fixed text:

| Cause | Questions |
|---|---|
| Two models in a row did not answer within 3 seconds each, so the 6 seconds were over | 9, 11, 23, 27 |
| One was silent, the next had used up its daily limit (429), the last was overloaded (503) | 30 |
| All were paused after that | 31 |
| The check refused a false sentence: "You cannot cancel this order" about an unpaid order, which can be cancelled | 20 |
| The check refused a true sentence. Corrected after the run | 7 |

So six of eight have one cause: **the free Gemini models are sometimes silent for more than 3 seconds, two of them at the same moment.** The caller still gets a true answer, only after 6 seconds and in fixed words.

**Changed after these runs:** the next model is now asked after 2.5 seconds of silence, while the silent one may still answer. Whether this brings the 54 is **not measured yet**. The same 60 questions are asked again on another day, because three runs had used up much of the free limit.

**Weak spots that are not false:** a question about something else ("what's the capital of France?") gets the status of the order without a word about the question. Some answers add a sentence that nobody asked for, such as "You cannot cancel this order".

# What is not tested

- **OpenAI.** There is no key. The same client and the same format are tested with the fake provider, but no real request was ever sent.
- **Whether customers like the answers.** Only whether they are true and fit the question.
- **Many customers at once with real models.** The free limit does not allow it.
- **False sentences of a kind that the check does not know.** It knows patterns, not meaning. Four were found on 2026-12-25 for an order that is READY without a refund: "Yes, that is correct" after a false claim, "The food has been dropped off at your door", "You will be reimbursed" and "Your money will be returned to you". They pass. No real model wrote one of them in our three runs. The facts are in every answer, so anybody can compare.

# History

- 2026-12-25: written with the first three runs. Later the same day the wait for a silent model was changed; a fourth run is open.
- 2026-12-25: approved by the owner.
- 2026-12-25: "no model can break this" was wrong and is corrected; four false sentences that pass are named.
