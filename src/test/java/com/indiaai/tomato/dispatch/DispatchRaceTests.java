package com.indiaai.tomato.dispatch;

import static com.indiaai.tomato.orders.TestOrders.statusOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.BlockedStatement;
import com.indiaai.tomato.support.BrokenTable;
import com.indiaai.tomato.support.TestUsers.User;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Forces the worst moment instead of hoping for it. A second connection locks what one side needs
 * last, so that side stops halfway and keeps its locks while the other side runs into them.
 */
@ApiTest
@Import(TestDispatch.class)
@ExtendWith(OutputCaptureExtension.class)
class DispatchRaceTests {

    private static final int OFFER_SECONDS = 30;

    // The first words of the statements that have to wait.
    private static final String INSERT_OFFER = "INSERT INTO offers";
    private static final String ASSIGN_RIDER = "UPDATE orders SET rider_id";
    private static final String CHANGE_LOAD = "UPDATE riders SET load";
    private static final String INSERT_EVENT = "INSERT INTO order_events";
    private static final String LOCK_ORDER_FOR_DISPATCH = "SELECT orders.status";
    private static final String LOCK_ORDER_FOR_CHANGE = "SELECT id, status, total";
    private static final String LOCK_OFFER = "SELECT status FROM offers";

    @Autowired private TestDispatch dispatch;
    @Autowired private Dispatcher dispatcher;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;

    @BeforeEach
    void startFresh() {
        dispatch.startFresh();
    }

    @Test
    void twoWorkersMakeOneOfferForOneOrder() throws Exception {
        User rider = dispatch.riderAt(100);
        dispatch.riderAt(200);
        UUID order = dispatch.readyOrder();
        try (Blocker blocker = new Blocker("LOCK TABLE offers IN SHARE MODE")) {
            CompletableFuture<Boolean> first =
                    CompletableFuture.supplyAsync(dispatcher::runNextStep);
            BlockedStatement.await(jdbc, INSERT_OFFER);

            assertThat(dispatcher.runNextStep()).as("the second worker finds nothing").isFalse();
            blocker.release();
            assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(dispatch.offerStatuses(order)).containsExactly("PENDING");
        assertThat(dispatch.offeredTo(rider)).containsExactly(order);
    }

    @Test
    void twoOrdersCannotTakeTheLastPlaceOfARider() throws Exception {
        User rider = dispatch.riderAt(100);
        setCapacity(rider, 1);
        UUID first = dispatch.readyOrder();
        UUID second = dispatch.readyOrder();
        try (Blocker blocker = new Blocker("LOCK TABLE offers IN SHARE MODE")) {
            CompletableFuture<Boolean> worker =
                    CompletableFuture.supplyAsync(dispatcher::runNextStep);
            BlockedStatement.await(jdbc, INSERT_OFFER);

            assertThat(dispatcher.runNextStep()).as("the second order was tried").isTrue();
            blocker.release();
            assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();
        }
        dispatch.letPass(second, 1);
        dispatch.runDueSteps();

        assertThat(dispatch.offeredTo(rider)).containsExactly(first);
        assertThat(dispatch.offerStatuses(second)).isEmpty();
        assertThat(dispatch.load(rider)).isEqualTo(1);
    }

    /** The other rider is free, and the worker must not wait for the first one. */
    @Test
    void aLockedRiderIsPassedOver() throws Exception {
        User locked = dispatch.riderAt(100);
        User next = dispatch.riderAt(200);
        UUID order = dispatch.readyOrder();
        try (Blocker _ =
                new Blocker("SELECT FROM riders WHERE id = '" + locked.id() + "' FOR UPDATE")) {
            dispatch.runDueSteps();
        }
        assertThat(dispatch.offeredTo(next)).containsExactly(order);
    }

    @Test
    void anAcceptJustBeforeTheEndBeatsTheExpiry() throws Exception {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        try (Blocker blocker = new Blocker("LOCK TABLE orders IN SHARE MODE")) {
            CompletableFuture<Integer> accept = acceptLater(rider, order);
            BlockedStatement.await(jdbc, ASSIGN_RIDER);
            // The offer itself is locked by the accept, so only the job can be made due.
            jdbc.sql("UPDATE dispatch_jobs SET due_at = now()").update();
            CompletableFuture<Boolean> worker =
                    CompletableFuture.supplyAsync(dispatcher::runNextStep);
            BlockedStatement.await(jdbc, LOCK_ORDER_FOR_DISPATCH);
            blocker.release();

            assertThat(accept.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(dispatch.offerStatuses(order)).containsExactly("ACCEPTED");
        assertThat(dispatch.load(rider)).isEqualTo(1);
        assertThat(dispatch.hasJob(order)).isFalse();
    }

    @Test
    void anAcceptDuringTheExpiryIsTooLate() throws Exception {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        dispatch.letPass(order, OFFER_SECONDS);
        try (Blocker blocker = new Blocker("LOCK TABLE riders IN SHARE MODE")) {
            CompletableFuture<Boolean> worker =
                    CompletableFuture.supplyAsync(dispatcher::runNextStep);
            BlockedStatement.await(jdbc, CHANGE_LOAD);
            CompletableFuture<Integer> accept = acceptLater(rider, order);
            BlockedStatement.await(jdbc, LOCK_ORDER_FOR_DISPATCH);
            blocker.release();

            assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(accept.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(dispatch.offerStatuses(order)).containsExactly("EXPIRED");
        assertThat(dispatch.load(rider)).isZero();
    }

    /**
     * The other transaction only locks and changes nothing. PostgreSQL then does not look at the
     * conditions of a waiting statement again, which is why the lock has a statement of its own.
     */
    @ParameterizedTest
    @ValueSource(strings = {"orders", "offers"})
    void anAcceptThatWaitedUntilTheEndIsTooLate(String lockedTable) throws Exception {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        UUID offer = dispatch.lastOffer(order);
        jdbc.sql("UPDATE offers SET expires_at = clock_timestamp() + interval '1 s' WHERE id = :id")
                .param("id", offer)
                .update();
        UUID row = lockedTable.equals("orders") ? order : offer;
        try (Blocker blocker =
                new Blocker(
                        "SELECT FROM " + lockedTable + " WHERE id = '" + row + "' FOR UPDATE")) {
            CompletableFuture<Integer> accept = acceptLater(rider, order);
            BlockedStatement.await(
                    jdbc, lockedTable.equals("orders") ? LOCK_ORDER_FOR_DISPATCH : LOCK_OFFER);
            assertThat(isOver(offer)).as("the accept came in time").isFalse();
            while (!isOver(offer)) {
                Thread.sleep(20);
            }
            blocker.release();

            assertThat(accept.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(dispatch.offerStatuses(order)).containsExactly("PENDING");
    }

    @Test
    void cancellingAfterAnAcceptTakesTheOrderBack() throws Exception {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        try (Blocker blocker = new Blocker("LOCK TABLE orders IN SHARE MODE")) {
            CompletableFuture<Integer> accept = acceptLater(rider, order);
            BlockedStatement.await(jdbc, ASSIGN_RIDER);
            CompletableFuture<Integer> cancel = cancelLater(order);
            BlockedStatement.await(jdbc, LOCK_ORDER_FOR_CHANGE);
            blocker.release();

            assertThat(accept.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(cancel.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(dispatch.offerStatuses(order)).containsExactly("CANCELLED");
        assertThat(dispatch.load(rider)).isZero();
    }

    @Test
    void acceptingDuringACancellationIsRefused() throws Exception {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        try (Blocker blocker = new Blocker("LOCK TABLE order_events IN SHARE MODE")) {
            CompletableFuture<Integer> cancel = cancelLater(order);
            BlockedStatement.await(jdbc, INSERT_EVENT);
            CompletableFuture<Integer> accept = acceptLater(rider, order);
            BlockedStatement.await(jdbc, LOCK_ORDER_FOR_DISPATCH);
            blocker.release();

            assertThat(cancel.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(accept.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(dispatch.offerStatuses(order)).containsExactly("CANCELLED");
        assertThat(dispatch.load(rider)).isZero();
    }

    @Test
    void theSameAcceptTwiceAtOnceSucceedsTwiceAndTakesOnePlace() throws Exception {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        try (Blocker blocker = new Blocker("LOCK TABLE orders IN SHARE MODE")) {
            CompletableFuture<Integer> first = acceptLater(rider, order);
            BlockedStatement.await(jdbc, ASSIGN_RIDER);
            CompletableFuture<Integer> second = acceptLater(rider, order);
            BlockedStatement.await(jdbc, LOCK_ORDER_FOR_DISPATCH);
            blocker.release();

            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(dispatch.load(rider)).isEqualTo(1);
    }

    /** Free running, in addition to the forced cases: 20 places, 30 orders, 4 workers. */
    @Test
    void manyWorkersFillEveryPlaceOnceAndNeverBlockEachOther(CapturedOutput output) {
        List<User> riders = List.of(dispatch.riderAt(100), dispatch.riderAt(200));
        riders.forEach(rider -> setCapacity(rider, 10));
        List<UUID> orders = Stream.generate(dispatch::readyOrder).limit(30).toList();

        // A rider who is locked at the wrong moment is passed over, so some orders need more
        // rounds.
        for (int round = 0;
                round < 20 && riders.stream().anyMatch(r -> dispatch.load(r) < 10);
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

        assertThat(riders).allMatch(rider -> dispatch.load(rider) == 10);
        assertThat(riders).allMatch(rider -> dispatch.offeredTo(rider).size() == 10);
        assertThat(orders.stream().mapToInt(order -> dispatch.offerStatuses(order).size()))
                .allMatch(offers -> offers <= 1)
                .filteredOn(offers -> offers == 1)
                .hasSize(20);
        assertThat(output).doesNotContain("Dispatch of order");
    }

    @Test
    void aFailureHalfwayLeavesNoOfferAndNoTakenPlace() {
        User rider = dispatch.riderAt(100);
        UUID order = dispatch.readyOrder();
        try (BrokenTable _ = new BrokenTable(jdbc, "offers")) {
            assertThat(dispatcher.runNextStep()).isTrue();
        }
        assertThat(dispatch.offerStatuses(order)).isEmpty();
        assertThat(dispatch.load(rider)).isZero();
        assertThat(dispatcher.runNextStep()).as("the job pauses").isFalse();

        dispatch.letPass(order, 5);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(rider)).containsExactly(order);
    }

    @Test
    void aBrokenJobDoesNotHoldUpTheOthers() {
        User rider = dispatch.riderAt(100);
        UUID broken = dispatch.readyOrder();
        UUID healthy = dispatch.readyOrder();
        jdbc.sql("ALTER TABLE offers ADD CONSTRAINT planted CHECK (order_id <> '" + broken + "')")
                .update();
        try {
            dispatch.runDueSteps();
        } finally {
            jdbc.sql("ALTER TABLE offers DROP CONSTRAINT planted").update();
        }
        assertThat(dispatch.offeredTo(rider)).containsExactly(healthy);
        assertThat(dispatch.hasJob(broken)).isTrue();
    }

    /** What PostgreSQL refuses even when the application is wrong. */
    @Test
    void theDatabaseRefusesASecondRiderAndAnImpossibleLoad() {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();

        assertThatThrownBy(() ->
                        jdbc.sql(
                                        """
                                        INSERT INTO offers (order_id, rider_id, created_at, expires_at)
                                        SELECT order_id, rider_id, now(), now() + interval '30 s'
                                        FROM offers WHERE order_id = :order
                                        """)
                                .param("order", order)
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("one_live_offer_per_order");
        for (int load : List.of(-1, 3)) {
            assertThatThrownBy(() ->
                            jdbc.sql("UPDATE riders SET load = :load WHERE id = :id")
                                    .param("load", load)
                                    .param("id", rider.id())
                                    .update())
                    .hasMessageContaining("load_within_capacity");
        }
    }

    private UUID offeredOrder() {
        UUID order = dispatch.readyOrder();
        dispatch.runDueSteps();
        assertThat(dispatch.offerStatuses(order)).containsExactly("PENDING");
        return order;
    }

    private CompletableFuture<Integer> acceptLater(User rider, UUID order) {
        UUID offer = dispatch.lastOffer(order);
        return CompletableFuture.supplyAsync(
                () -> statusOf(dispatch.accept(rider, rider.id(), offer)));
    }

    private CompletableFuture<Integer> cancelLater(UUID order) {
        return CompletableFuture.supplyAsync(() ->
                statusOf(
                        dispatch.orders.changeStatus(
                                dispatch.orders.admin, order, "'status': 'CANCELLED'")));
    }

    private void setCapacity(User rider, int capacity) {
        jdbc.sql("UPDATE riders SET capacity = :capacity WHERE id = :id")
                .param("capacity", capacity)
                .param("id", rider.id())
                .update();
    }

    private boolean isOver(UUID offer) {
        return jdbc.sql("SELECT expires_at <= clock_timestamp() FROM offers WHERE id = :id")
                .param("id", offer)
                .query(Boolean.class)
                .single();
    }

    /** A transaction of somebody else that holds one lock. */
    private final class Blocker implements AutoCloseable {

        private final Connection connection;

        Blocker(String lock) throws SQLException {
            connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(lock);
            }
        }

        void release() throws SQLException {
            connection.rollback();
        }

        @Override
        public void close() throws SQLException {
            connection.rollback();
            connection.setAutoCommit(true);
            connection.close();
        }
    }
}
