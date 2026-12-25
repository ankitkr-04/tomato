# How we test

What kinds of tests there are, how to run them, how a race is forced, and how to add a test. What every single class proves: [TEST-0001](testing/TEST-0001-test-overview.md).

## In one minute

```sh
./gradlew check
```

This runs 772 scenarios, the formatting and the compiler warnings. It needs JDK 27 and a running Docker, because the tests start their own PostgreSQL 19. They never touch the development database. Every push runs the same, and a push with a failing test is refused.

## The kinds of tests

| Kind | Question it answers | Needs | How to run it |
|---|---|---|---|
| **Fast tests** | Is a rule calculated correctly? Examples: arrival time, signature, who bears a loss | Nothing | `./gradlew fastTest`, also before each commit |
| **Tests of the whole application** | Does a real HTTP request against a real PostgreSQL do the right thing? | Docker | `./gradlew test` |
| **Forced races** (part of the ones above) | What happens at the worst possible moment? | Docker | Those of dispatch: `./gradlew test --tests '*RaceTests'` |
| **Postman collections** | Does each endpoint answer as described, seen from outside? 95 requests | The running application, Node.js, `jq` | `scripts/run-postman.sh` ([RUN-0003](runbooks/RUN-0003-postman.md)) |
| **Simulator** | Does a whole busy evening work? 200 orders, 100 riders, everything sent twice | The running application, Python 3 | `./simulator.py` ([TEST-0003](testing/TEST-0003-simulator.md)) |
| **Load tests** | How fast is it, how much memory does it need, does a rule break under load? | Docker, for most of them k6 | `scripts/benchmarks/*.sh` ([benchmarks](README.md#benchmarks)) |
| **Questions to the real AI** | Are the answers good? Somebody reads them | A key for Gemini | `scripts/benchmarks/support-questions.sh` ([TEST-0002](testing/TEST-0002-ai-support.md)) |

The first three say yes or no and run by themselves. The others are started by hand, before a release or when their part has changed.

**Only a part:**

```sh
./gradlew test --tests '*DispatchRaceTests'
./gradlew test --tests '*DispatchRaceTests.twoOrdersCannotTakeTheLastPlaceOfARider'
```

After a failure, the report stands in `build/reports/tests/test/index.html`.

## The ideas behind them

1. **The real thing.** Whole application, real HTTP, real PostgreSQL 19. A replaced database has neither our SQL nor our locks, and that is where the mistakes are.
2. **A race is forced, not hoped for.** See the next part.
3. **Time is moved, not waited for.** A test writes a time in the past into a row, or has its own clock. Nobody waits 30 seconds for an offer to end.
4. **Expected results are written by hand.** If the test calculated them with our code, both would make the same mistake.
5. **After a refusal we look at the database.** A 409 is only right if nothing was changed.
6. **Nothing happens by chance.** The background workers are off, and the test runs each step itself. One class switches them on.

## How a race is forced

Two threads that start "at the same time" almost never meet in the wrong moment. Such a test is green even when the code is wrong. So we stop the first one at the dangerous point:

```mermaid
sequenceDiagram
    participant T as Test
    participant P as PostgreSQL
    participant W1 as Worker 1
    participant W2 as Worker 2
    T->>P: lock the table of offers
    W1->>P: locks rider R, wants to save the offer
    Note over W1,P: has to wait for the lock
    T->>P: is worker 1 really waiting?
    P-->>T: yes
    W2->>P: looks for a rider too
    P-->>W2: R is locked, so nobody
    T->>P: release the lock
    P-->>W1: offer saved
    T->>P: one offer, one place taken?
```

In the code (shortened from `DispatchRaceTests`):

```java
try (Blocker blocker = new Blocker(dataSource, "LOCK TABLE offers IN SHARE MODE")) {
    var worker = CompletableFuture.supplyAsync(dispatcher::runNextStep);
    BlockedStatement.await(jdbc, INSERT_OFFER);   // fails if nobody ever waits

    dispatcher.runNextStep();                     // the second worker, in the worst moment
    blocker.release();
    worker.get(10, TimeUnit.SECONDS);
}
assertThat(dispatch.load(rider)).isEqualTo(1);
```

If the first worker never waits, the race did not take place and the test fails. All races of dispatch with their result: [How dispatch works](DISPATCH.md#the-worst-moments).

## Tests that notice what was forgotten

| Somebody ... | Fails in |
|---|---|
| adds an endpoint and does not say who may use it | `AccessMatrixTests` |
| adds an endpoint and does not describe its errors | `DocsAndHealthTests` |
| misspells a setting | `ConfigurationFilesTests` |
| changes the legal steps of an order only in Java, or only in the database | `OrderDatabaseTests` |

## Does a test find anything?

A test that has never failed proves little. So we put mistakes into a copy of the code on purpose, one at a time, and look whether a test notices: 13 in dispatch, 16 in AI support, 20 in pairs of orders, 9 in the rate limits, 3 in the end of unpaid orders. A few were missed at first, and each of them led to a new test. First the unchanged copy must pass, otherwise a broken copy looks like a found mistake.

The simulator was checked in the same way with three faults, and named each one.

## Adding a test

1. **Write down the rule** as the name of the test: `aFailureHalfwayLeavesNoOfferAndNoTakenPlace`.
2. **Choose the lowest layer that can prove it.** A calculation: a plain test with `@Tag("fast")`. A rule that needs SQL, locks, roles or HTTP: `@ApiTest`, which uses the whole application. Most classes share one that is started once.
3. **Use the helpers** in [testing](../src/test/java/com/indiaai/tomato/testing): `TestUsers` for people with tokens, `Blocker` and `BlockedStatement` for a race, `BrokenTable` for a database that refuses to write.
4. **See it fail** without the change, then pass with it.
5. **Add its line** to [TEST-0001](testing/TEST-0001-test-overview.md).

## Results

| What | Last result, 25 December 2026 |
|---|---|
| Automatic tests | 772 of 772 passed ([each one](testing/results/automatic-tests.md)) |
| Simulator on the public server, 300 orders in 2 minutes | 300 delivered, no rule broken |
| Postman on the public server | 95 of 95 requests as expected |
| 60 questions to the real Gemini | No false answer. 52 worded by a model, 8 by the fixed text; the goal was 54 |

## What we do not test

- **A user interface.** There is none.
- **The server itself** has no automatic test. It is checked by hand after each deployment ([RUN-0004](runbooks/RUN-0004-deployment.md)).
- **A restart in the middle of a busy evening** was not played. That a step which fails leaves nothing behind is tested.
- **Attacks by a specialist.** We tested the attacks that we know ([Security](SECURITY_DESIGN.md)).
