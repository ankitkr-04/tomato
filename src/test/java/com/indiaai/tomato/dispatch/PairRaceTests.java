package com.indiaai.tomato.dispatch;

import static com.indiaai.tomato.dispatch.TestDispatch.north;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.BlockedStatement;
import com.indiaai.tomato.testing.Blocker;
import com.indiaai.tomato.testing.BrokenTable;
import com.indiaai.tomato.testing.TestUsers.User;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Forced like {@link DispatchRaceTests}, for a rider who is asked because of the route. */
@ApiTest
@Import(TestDispatch.class)
@ExtendWith(OutputCaptureExtension.class)
class PairRaceTests {

    // The first words of the statements that have to wait.
    private static final String INSERT_OFFER = "INSERT INTO offers";
    private static final String READ_FREE_RIDERS = "SELECT lat, lng FROM rider_locations";

    @Autowired private TestDispatch dispatch;
    @Autowired private Dispatcher dispatcher;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;

    @BeforeEach
    void startFresh() {
        dispatch.startFresh();
    }

    @Test
    void twoOrdersCannotTakeTheOnePlaceOfACollectingRider() throws Exception {
        User collecting = dispatch.riderAt(100);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        UUID second = dispatch.readyOrder(3);
        UUID third = dispatch.readyOrder(3);
        try (Blocker blocker = new Blocker(dataSource, "LOCK TABLE offers IN SHARE MODE")) {
            CompletableFuture<Boolean> worker = stepLater();
            BlockedStatement.await(jdbc, INSERT_OFFER);

            assertThat(dispatcher.runNextStep()).as("the third order was tried").isTrue();
            blocker.release();
            assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();
        }
        dispatch.letPass(third, 1);
        dispatch.runDueSteps();

        assertThat(dispatch.pairedWith(second)).contains(first);
        assertThat(dispatch.offerStatuses(third)).isEmpty();
        assertThat(dispatch.load(collecting)).isEqualTo(2);
    }

    /** The worker goes on without waiting, and keeps nothing of the rider whom it passed over. */
    @Test
    void aLockedRiderIsPassedOverAndNotHeld() throws Exception {
        User locked = dispatch.riderAt(1000);
        dispatch.acceptedOrder(locked, north(2));
        User next = dispatch.riderAt(3000);
        UUID order = dispatch.readyOrder(3);
        dispatch.readyOrder(3);
        String lockRider = "SELECT FROM riders WHERE id = '" + locked.id() + "' FOR UPDATE";
        try (Blocker rider = new Blocker(dataSource, lockRider);
                Blocker table = new Blocker(dataSource, "LOCK TABLE offers IN SHARE MODE")) {
            CompletableFuture<Boolean> worker = stepLater();
            BlockedStatement.await(jdbc, INSERT_OFFER);
            rider.release();
            // Fails at once if the worker, which is still in its transaction, holds the rider.
            try (Blocker _ = new Blocker(dataSource, lockRider + " NOWAIT")) {
                table.release();
                assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();
            }
        }
        assertThat(dispatch.offeredTo(next)).containsExactly(order);
        assertThat(dispatch.pairedWith(order)).isEmpty();
        assertThat(dispatch.load(locked)).isEqualTo(1);
    }

    /** The worker has read the first order, and it changes before the worker locks the rider. */
    @ParameterizedTest(name = "{0}: load {1}, pair {2}")
    @CsvSource({"PICKED_UP, 2, true", "CANCELLED, 1, false"})
    void theFirstOrderChangesAfterItWasRead(String change, int load, boolean pair)
            throws Exception {
        User collecting = dispatch.riderAt(100);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        UUID second = dispatch.readyOrder(3);
        try (Blocker blocker =
                new Blocker(dataSource, "LOCK TABLE rider_locations IN ACCESS EXCLUSIVE MODE")) {
            CompletableFuture<Boolean> worker = stepLater();
            BlockedStatement.await(jdbc, READ_FREE_RIDERS);
            User caller = change.equals("CANCELLED") ? dispatch.orders.admin : collecting;
            dispatch.change(caller, first, change, 200);
            blocker.release();
            assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(dispatch.offeredTo(collecting)).containsExactly(second);
        assertThat(dispatch.pairedWith(second).isPresent()).isEqualTo(pair);
        assertThat(dispatch.load(collecting)).isEqualTo(load);
        assertThat(dispatch.orders.status(first)).isEqualTo(change);
    }

    /**
     * Whoever changes the first order locks it and may need its rider next. A worker that held the
     * rider and waited for that order would be a deadlock. So storing the pair must not wait.
     */
    @Test
    void storingThePairDoesNotWaitForTheFirstOrder() throws Exception {
        User collecting = dispatch.riderAt(100);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        UUID second = dispatch.readyOrder(3);
        try (Blocker _ =
                new Blocker(
                        dataSource,
                        "SELECT FROM orders WHERE id = '" + first + "' FOR NO KEY UPDATE")) {
            assertThat(stepLater().get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(dispatch.pairedWith(second)).contains(first);
        }
    }

    /** Free running: 5 collecting riders with one place each, 12 orders, 4 workers. */
    @Test
    void manyWorkersFillEveryPlaceOnce(CapturedOutput output) {
        List<User> riders = Stream.generate(() -> dispatch.riderAt(100)).limit(5).toList();
        riders.forEach(rider -> dispatch.setCapacity(rider, 1));
        for (int i = 0; i < 5; i++) {
            UUID order = dispatch.readyOrder(2);
            dispatch.runDueSteps();
            User asked =
                    riders.stream()
                            .filter(r -> !dispatch.offeredTo(r).isEmpty())
                            .findFirst()
                            .orElseThrow();
            dispatch.accept(asked, asked.id(), dispatch.lastOffer(order)).expectStatus().isOk();
        }
        riders.forEach(rider -> dispatch.setCapacity(rider, 2));
        List<UUID> orders = Stream.generate(() -> dispatch.readyOrder(3)).limit(12).toList();

        // A rider who is locked at the wrong moment is passed over, so some need more rounds.
        for (int round = 0;
                round < 20 && riders.stream().anyMatch(r -> dispatch.load(r) < 2);
                round++) {
            jdbc.sql(
                            """
                            UPDATE dispatch_jobs SET due_at = now()
                            WHERE NOT EXISTS (SELECT FROM offers WHERE offers.order_id = dispatch_jobs.order_id)
                            """)
                    .update();
            CompletableFuture.allOf(
                            IntStream.range(0, 4)
                                    .mapToObj(
                                            _ -> CompletableFuture.runAsync(dispatch::runDueSteps))
                                    .toArray(CompletableFuture[]::new))
                    .join();
        }

        assertThat(riders).allMatch(rider -> dispatch.load(rider) == 2);
        assertThat(riders).allMatch(rider -> dispatch.offeredTo(rider).size() == 1);
        List<UUID> offered =
                orders.stream().filter(order -> !dispatch.offerStatuses(order).isEmpty()).toList();
        assertThat(offered).hasSize(5).allMatch(order -> dispatch.offerStatuses(order).size() == 1);
        assertThat(output).doesNotContain("Dispatch of order");
    }

    @Test
    void aFailureHalfwayLeavesNoOfferAndTheOldLoad() {
        User collecting = dispatch.riderAt(100);
        dispatch.acceptedOrder(collecting, north(2));
        UUID second = dispatch.readyOrder(3);
        try (BrokenTable _ = new BrokenTable(jdbc, "offers")) {
            assertThat(dispatcher.runNextStep()).isTrue();
        }
        assertThat(dispatch.offerStatuses(second)).isEmpty();
        assertThat(dispatch.load(collecting)).isEqualTo(1);
    }

    private CompletableFuture<Boolean> stepLater() {
        return CompletableFuture.supplyAsync(dispatcher::runNextStep);
    }
}
