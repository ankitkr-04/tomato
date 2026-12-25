package com.indiaai.tomato.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.BlockedStatement;
import com.indiaai.tomato.testing.Blocker;
import com.indiaai.tomato.testing.BrokenTable;
import com.indiaai.tomato.testing.TestUsers;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The races between the cleanup and a payment are in PaymentTests. */
@ApiTest
class UnpaidOrdersTests {

    private static final Duration TOO_LONG = Duration.ofSeconds(3601);
    private static final Duration JUST_IN_TIME = Duration.ofSeconds(3590);

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;
    @Autowired private DataSource dataSource;
    @Autowired private ScheduledTaskHolder scheduled;

    private TestOrders orders;

    @BeforeEach
    void createUsers() {
        orders = new TestOrders(client, jdbc, users);
    }

    @Test
    void anOrderIsCancelledWhenItWasNotPaidInTime() {
        UUID young = orderOfAge(OrderStatus.PLACED, JUST_IN_TIME);
        UUID old = orderOfAge(OrderStatus.PLACED, TOO_LONG);

        orders.cancelUnpaid();

        assertThat(orders.status(young)).isEqualTo("PLACED");
        orders.get(orders.customer, old)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("CANCELLED")
                .jsonPath("$.reason")
                .isEqualTo("NOT_PAID")
                .jsonPath("$.refund_due")
                .isEqualTo(false);
        assertThat(orders.events(old)).containsExactly("PLACED>CANCELLED by system");
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = "PLACED", mode = EnumSource.Mode.EXCLUDE)
    void everyOtherOrderStaysAsItIs(OrderStatus status) {
        UUID order = orderOfAge(status, TOO_LONG);
        orders.cancelUnpaid();
        assertThat(orders.status(order)).isEqualTo(status.name());
        assertThat(orders.events(order)).isEmpty();
    }

    @Test
    void moreThanOneBatchEndsAtOnce() {
        List<UUID> many =
                IntStream.rangeClosed(0, 2 * UnpaidOrders.BATCH)
                        .mapToObj(_ -> orderOfAge(OrderStatus.PLACED, TOO_LONG))
                        .toList();
        orders.cancelUnpaid();
        assertThat(many).allMatch(order -> orders.status(order).equals("CANCELLED"));
    }

    /** As with two servers. The second one must not wait, and nothing may be written twice. */
    @Test
    void twoCleanupsAtTheSameMomentCancelOnce() throws Exception {
        UUID order = orderOfAge(OrderStatus.PLACED, TOO_LONG);
        try (Blocker blocker =
                new Blocker(dataSource, "LOCK TABLE order_transitions IN ACCESS EXCLUSIVE MODE")) {
            CompletableFuture<Void> first = CompletableFuture.runAsync(orders::cancelUnpaid);
            BlockedStatement.await(jdbc, "WITH due");
            orders.cancelUnpaid();
            blocker.release();
            first.get(10, TimeUnit.SECONDS);
        }
        assertThat(orders.events(order)).containsExactly("PLACED>CANCELLED by system");
    }

    @Test
    void aFailureLeavesTheOrderForTheNextTime() {
        UUID order = orderOfAge(OrderStatus.PLACED, TOO_LONG);
        try (BrokenTable _ = new BrokenTable(jdbc, "order_events")) {
            assertThatThrownBy(orders::cancelUnpaid).hasMessageContaining("planted failure");
        }
        assertThat(orders.status(order)).isEqualTo("PLACED");
        orders.cancelUnpaid();
        assertThat(orders.status(order)).isEqualTo("CANCELLED");
    }

    @Test
    void zeroLetsOrdersWaitForEver() {
        UUID order = orderOfAge(OrderStatus.PLACED, Duration.ofDays(30));
        orders.cancelUnpaid(Duration.ZERO);
        assertThat(orders.status(order)).isEqualTo("PLACED");
    }

    /** All other tests call the cleanup themselves and would not notice that nobody else does. */
    @Test
    void theApplicationLooksOnceAMinute() {
        assertThat(scheduled.getScheduledTasks())
                .filteredOn(task -> task.toString().contains("UnpaidOrders.cancelOld"))
                .singleElement()
                .extracting(task -> ((FixedDelayTask) task.getTask()).getIntervalDuration())
                .isEqualTo(Duration.ofMinutes(1));
    }

    private UUID orderOfAge(OrderStatus status, Duration age) {
        UUID order = orders.orderWith(status);
        orders.makeOld(order, age);
        return order;
    }
}
