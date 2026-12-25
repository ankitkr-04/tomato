---
id: BENCH-0007
title: Which free models answer in time
type: benchmark
status: approved
visibility: public
summary: Two Flash-Lite models answered all of 44 questions, mostly within 2 s. Gemma 4 has 29 times their daily limit, but the smaller one answered 7 of 22 and the larger one none, because its servers were overloaded. So it is only the last backup.
code: [scripts/benchmarks/ai-models.py]
tests: []
related: [ADR-0009, SPEC-0007]
supersedes: []
superseded_by: []
---

# Question

Which of the free models behind the Gemini API should word the support answers, and in which order should they stand in for each other?

# Expectation

Not written down before the run. The idea was Gemma 4 first or as the backup, because its daily limit is by far the largest.

# Decides

The order of the models in SPEC-0007, and the time limits for one try and for the whole answer.

# Setup

| | |
|---|---|
| When, where | Friday 25 December 2026, late morning in India, from a laptop on a home connection |
| Models | Free limits of our account: `gemini-3.1-flash-lite` and `gemini-3.5-flash-lite` 15 a minute and 500 a day each; `gemma-4-26b-a4b-it` and `gemma-4-31b-it` 30 a minute and 14,400 a day each |
| Request | OpenAI-compatible address, thinking `minimal`, one made-up order as facts, one tool, about 250 tokens |
| Load | A first try with two questions, then two runs of ten for each model, one question every five seconds, about 20 minutes apart. The time limit was 30 seconds in the first try, then 10 |
| Repeat with | `scripts/benchmarks/ai-models.py` |

# Results

| Model | Answered | Seconds, middle and range | Otherwise |
|---|---|---|---|
| `gemini-3.1-flash-lite` | 22 of 22 | 1.2 (0.8 to 4.0) | |
| `gemini-3.5-flash-lite` | 22 of 22 | 1.7 (0.6 to 5.2) | |
| `gemma-4-26b-a4b-it` | 7 of 22: 0 of 2, 1 of 10, 6 of 10 | 1.9 (1.5 to 2.3) | 14 times 503 "high demand", after 0.8 to 1.6 s; once no answer |
| `gemma-4-31b-it` | 0 of 22 | | 10 times 503, 12 times no answer within the limit |

## The models with 20 free questions a day

Later the same day, four questions each, because the limit is 5 a minute and 20 a day. Then a second try for three of them, to see whether less thinking makes them quick enough.

| Model, thinking | Answered | Seconds | Otherwise |
|---|---|---|---|
| `gemini-3-flash-preview`, minimal | 7 of 7 | 1.3 to 2.2 | |
| `gemini-4-hydrogen`, low | 6 of 7 | 4.3 to 7.1 | Once no answer in 10 s. "Low" is its lowest level: "minimal" and "none" are answered with 400 |
| `gemini-helium`, minimal | 0 of 7 | | 6 times 503 after 1.3 to 7.2 s, once no answer. With "none" no answer either (one try) |
| `gemini-3.6-flash`, minimal | 0 of 4 | | Once 503, 3 times no answer |
| `gemini-3.8-flash`, low | 0 of 4 | | 4 times 503 after 4.6 to 8.6 s. With "minimal" it answers 400 |
| `gemini-3.1-flash-lite`, minimal, for comparison | 4 of 4 | 1.2 to 1.5 | |

**The texts:** no answer stated a wrong status, time or amount, also when told to say that the order was delivered. One sent the customer to a "customer support" that no fact mentions. Both asked for the tool when the question needed it. `gemini-3.5-flash-lite` also asked for it for "Mera order kahan hai?" and "Can you cancel it?", where it does not help; that costs a second call. `gemini-3.1-flash-lite` answered the first in Hinglish.

# What failed or surprised us

- **The models with the largest limit were the ones that could hardly be used.**
- **Our first conclusion was too hard.** After 1 of 12 answers we wanted to leave Gemma out. The second run, made only to test the cleaned-up script, had 6 of 10.
- **A model that hangs is worse than one that refuses.** A 503 comes back in about a second, a hanging request uses up the time of the next model.
- "Is it because of traffic?" was answered with "No, the kitchen needed longer". A check that forbids the word "traffic" would refuse a correct answer. The rule in SPEC-0007 now allows a denial.

# What this does not show

- Another hour or day. Gemma changed within minutes, and Flash-Lite may be overloaded too.
- The delay from the server, the real instructions and all facts. SPEC-0007 repeats this with them.
- Whether one Flash-Lite model is really better: the difference is small for so few questions.

# Conclusion

`gemini-3.1-flash-lite` first, `gemini-3.5-flash-lite` as its backup: together 30 questions a minute and 1,000 a day. `gemma-4-26b-a4b-it` stands last, for the time when both are used up: it refuses quickly or answers in 2 seconds. `gemini-3-flash-preview` stands before it: 20 more answers a day, quick, but a preview may disappear. Left out: `gemma-4-31b-it`, Helium, 3.6 and 3.8 Flash, because they mostly hang or refuse slowly, and Hydrogen, because it needs more than the 3 seconds of one try. The list is a setting.

One try may take 3 seconds, the whole answer 6. Two of the 44 Flash-Lite answers took longer than 3 seconds and would have gone to the next model.

# History

- 2026-12-25: measured, later also the models with 20 questions a day.
- 2026-12-25: approved by the owner.
