---
id: TEST-0001
title: What the tests prove, and why they work this way
type: test
status: approved
visibility: public
summary: Every test class of the project with the rule it proves and the reason for its design, and the result of the last full run.
code: [scripts/test-report.py]
tests: [src/test/java/com/indiaai/tomato]
related: [SPEC-0001, SPEC-0002, SPEC-0003, SPEC-0004, SPEC-0005, SPEC-0006, SPEC-0007, SPEC-0008, SPEC-0009, SPEC-0010, DOM-0003, RUN-0002, TEST-0002, TEST-0003]
supersedes: []
superseded_by: []
---

# What must be true

The rules stand in the [specifications and domain rules](../README.md). Each specification lists its own acceptance tests. This page says which class proves them.

# How it is tested

An introduction with the commands: [How we test](../TESTING.md). **Five ideas behind all tests:**

1. **Real HTTP, real PostgreSQL 19.** Most tests send a request to the whole application. A replaced database would have neither our SQL nor our locks, and those are where the mistakes are.
2. **A race is forced, not hoped for.** A second connection holds a lock until PostgreSQL reports that the request is waiting for it. Only then the test goes on. A race that did not happen would prove nothing.
3. **Time is moved, not waited for.** The test writes a time in the past into a row, or has a clock of its own. Nobody waits 30 seconds for an offer to end.
4. **The expected result is written by hand,** never calculated with the code under test. Otherwise both would make the same mistake.
5. **After a refusal, the test looks whether something was changed,** not only at the answer.

Workers and the refresh of live tracking are off in the tests. Each test runs the steps itself, so nothing happens by chance.

## Whole application

| Test | Proves | How, and why like this |
|---|---|---|
| `AccessMatrixTests` | Each role reaches exactly its endpoints | Reads all registered routes and fails for one that is not in its list. So nobody can add an endpoint and forget who may use it |
| `ErrorFormatTests` | Every failure has the same format and shows nothing internal | Also requests that fail before our code runs, such as a refused address |
| `NoDatabaseConnectionTests` | Without a free connection the answer is 503 after 3 seconds | Takes all connections of the pool. The default would be 30 seconds (BENCH-0005) |
| `ConfigurationFilesTests` | No setting is misspelled or has a wrong type | Spring ignores an unknown key silently. Runs without starting the application |
| `DocsAndHealthTests` | The API page lists every endpoint and every status; no other management page is open | The list is written by hand, so a new endpoint fails until somebody has thought about its errors |

## Login and users (SPEC-0001)

| Test | Proves | How, and why like this |
|---|---|---|
| `LoginTests` | Wrong password and unknown user look the same; too many logins at once get 503 | Occupies every place for a password hash, because a hash is expensive on purpose |
| `TokenTests` | Broken, expired, foreign and incomplete tokens are refused | Signs tokens itself, each with one mistake |
| `UserCreationTests` | One account for one name, also at the same moment | Forced race; a table that refuses to write proves that nothing is left behind |
| `AdminBootstrapTests`, `StartupRulesTests` | The first admin is created once; the application does not start with a weak secret | A wrong secret must be found at the start, not at the first login |

## Orders (SPEC-0002, DOM-0001)

| Test | Proves | How, and why like this |
|---|---|---|
| `OrderCreationTests` | The same key makes one order | Forced race, then 8 free-running requests as an addition |
| `OrderStatusTests` | Every change of status, for every role | A matrix with a line for each of the 49 pairs, written by hand. Two changes at once: both orders of them are played |
| `OrderDatabaseTests` | PostgreSQL refuses an illegal status even when the application is wrong, and knows the same pairs as Java | The rule exists twice, so a test compares both |
| `CancellationRulesTests` | Who bears the loss | A table of values without a database: the rule needs none |
| `UnpaidOrdersTests` (ADR-0016) | An unpaid order ends after an hour, and nothing else does | The time of creation is moved into the past. Two cleanups at once are forced: the first one stops at the trigger of `orders`, whose table the test has locked. One test only asks whether the application really looks once a minute, because all others call the step themselves |
| `OrderPropertiesTests` | Impossible times stop the start | Values without a database |

## Payments (SPEC-0006)

| Test | Proves | How, and why like this |
|---|---|---|
| `WebhookSignatureTests` | Only a right, fresh signature is accepted | One signature was made outside the project, so code and test cannot share a mistake |
| `PaymentTests` | An event counts once; payment and cancellation fit together in any order | Forced races: the same event twice, two events for one order, one event for two orders, both orders of payment and cancellation, and of payment and the end of an unpaid order |

## Rider locations (SPEC-0003)

| Test | Proves | How, and why like this |
|---|---|---|
| `RiderPingTests` | Only the rider can write their position; an old ping does not replace a newer one; a ping never waits for dispatch | Holds the lock of dispatch while a ping arrives |
| `NearestRiderTests` | The nearest free rider who is online is found | The distances were calculated outside the project. Asks the store directly, because the search has no endpoint |

## Dispatch (SPEC-0004, DOM-0002, DOM-0003)

| Test | Proves | How, and why like this |
|---|---|---|
| `OfferTests` | Who is asked, for how long, and who comes next | One step at a time, with offers moved into the past |
| `DispatchRaceTests` | Never two riders for one order, never more orders than a rider can carry | Nine forced races, such as an accept during the expiry. Then many workers at once, and the database is asked for broken rules |
| `DispatchWorkersTests` | The whole flow works without help | The only class with running workers |
| `PairTests` (SPEC-0010) | In a surge a rider who is already collecting there is asked, and nobody who does not fit | One situation, changed in one point each time: food picked up, no free place, offline, wrong direction. The unchanged situation is a case too and must give a pair, otherwise the others would prove nothing |
| `PairRaceTests` (SPEC-0010) | A second order breaks no rule of the first | Forced races: the last place, a locked rider, the first order picked up or cancelled in the middle |
| `SurgeTests` (SPEC-0010) | More waiting orders than free riders, counted around the restaurant | Values without a database |
| `DispatchMigrationTests`, `DispatchPropertiesTests` | Orders from before dispatch existed get a rider; the waits grow as they should | Builds a database as it was before, puts orders in, then updates it |

## Live tracking (SPEC-0005)

| Test | Proves | How, and why like this |
|---|---|---|
| `ArrivalRuleTests` | The table of arrival times | All points lie on one meridian, where a distance can be calculated by hand |
| `RouteRuleTests` (SPEC-0010) | The time with several orders, and how much later the second customer gets the food | One kilometre is a ride of 252 seconds, so every way can be added by hand |
| `TrackingStreamTests` | Which event is sent when | A recorder instead of a connection, and a clock to turn, because "30 seconds later" cannot be waited for |
| `TrackingTests` | What a real client receives, and that support names the same arrival time | A client that reads line by line like `curl -N` |
| `TrackingLimitsTests` | A client that stops reading delays nobody | An application of its own with small limits, so that a test can reach them |
| `TrackingThreadTests` | Events come by themselves, and open streams do not hold up a stop | A second application with the real refresh |

## AI support (SPEC-0007)

See [TEST-0002](TEST-0002-ai-support.md).

## Evaluation hook (SPEC-0008)

| Test | Proves | How, and why like this |
|---|---|---|
| `ActorHookTests` | The answer has exactly the shape of the brief; 450 people in one request, each with a working token; restaurants exactly at the named point, customers and riders around it | The names of the fields are compared exactly, because the organisers' tests depend on them. The distance is calculated by the database, not by the code under test |
| `ActorHookDisabledTests` | Without the switch the endpoint does not exist | Runs without a profile, like the server, and compares the answer with one for an unknown address |

## Rate limits (SPEC-0009)

| Test | Proves | How, and why like this |
|---|---|---|
| `RateLimiterTests` | Exactly the allowed number passes, and the named wait is exact | A clock of its own, also at the point where it overflows. Eight threads at a clock that stands still: each request too many would be a mistake |
| `RetryAfterTests` | The wait is rounded up | A wait of 3 ms would otherwise become "come back in 0 seconds" |
| `RateLimitPropertiesTests` | 0 switches a limit off, impossible values stop the start | Looks at what was registered, without starting the application |
| `RateLimitTests` | 429 with the wait, for the user and not the token; nothing is changed; open routes are never limited | An application of its own with a burst of 4, where a place comes back after an hour, so a slow computer changes nothing |

# Did the tests find mistakes?

Mistakes were planted on purpose in a copy of the project, to see whether a test notices: a missing `IS NOT TRUE`, a square that is too narrow, 13 mistakes in dispatch, others in tracking and support, 9 in the rate limits (time without requests that saves up more than one burst was noticed only after a new test), 20 in pairs and surge, and 3 in the end of unpaid orders. Three of those 20 were missed at first: a rider who collects from several restaurants, a surge counted over the whole city, and orders with an open offer counted as waiting. Each one that was not noticed led to a new test.

# Results

25 December 2026, with everything up to the end of unpaid orders:

| Part | Scenarios | Failed |
|---|---|---|
| Whole application, shared code | 26 | 0 |
| Login and users | 39 | 0 |
| Orders | 129 | 0 |
| Payments | 73 | 0 |
| Rider locations | 48 | 0 |
| Dispatch, with pairs and surge | 71 | 0 |
| Live tracking | 67 | 0 |
| AI support | 286 | 0 |
| Rate limits | 18 | 0 |
| Evaluation hook | 15 | 0 |
| **All** | **772** | **0** |

[Every scenario with its result](results/automatic-tests.md) stands in a table of its own, failed ones first.

A test method with a table of values counts once for each row. AI support has so many because each sentence for the check is one scenario.

# What is not tested

- **Load** is measured, not tested: see the benchmarks. A whole evening from outside is played by the simulator ([TEST-0003](TEST-0003-simulator.md)).
- **The deployment** is tried by hand: [RUN-0004](../runbooks/RUN-0004-deployment.md) says what was tried and what was not.
- **Real AI models** are asked by hand (TEST-0002), because they cost the daily limit and answer differently each time.

# Repeat it

```sh
./gradlew check
```

Runs everything, also formatting and warnings, in two processes with one PostgreSQL each. `scripts/test-report.py` then writes the table of all scenarios. Only the tests without Docker: `./gradlew fastTest`.

# History

- 2026-12-25: written, with the state of all parts up to AI support.
- 2026-12-25: rate limits added. The first full run failed: the tests of AI support ask more than 30 questions in a few seconds as one customer. The burst was raised to 60, and the limit for questions is off in the test profile.
- 2026-12-25: pairs and surge added. Older tests of tracking and support failed, because the rider that all tests share carried up to 11 old orders, and the arrival time now counts all of them. The tests take those orders away first; what they expect was not changed. One test of the streams failed once by chance: it did not wait until an event was really sent. It waits now.
- 2026-12-25: approved by the owner.
- 2026-12-25: the end of unpaid orders added (ADR-0016). A new test of support failed first, because the customer that all tests share still had unfinished orders of other tests. It ends them before it starts.
