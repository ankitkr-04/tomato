package com.indiaai.tomato.orders;

import static com.indiaai.tomato.orders.TestOrders.statusOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.BlockedStatement;
import com.indiaai.tomato.support.BrokenTable;
import com.indiaai.tomato.support.TestUsers;
import com.indiaai.tomato.support.TestUsers.User;
import java.sql.Connection;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@ApiTest
class OrderStatusTests {

    private static final String LOCKING_READ = "SELECT id, status, total";

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;
    @Autowired private DataSource dataSource;
    @Autowired private OrderService service;

    private TestOrders orders;

    @BeforeEach
    void createUsers() {
        orders = new TestOrders(client, jdbc, users);
    }

    /**
     * Written out by hand from DOM-0001. Columns: the order's customer, restaurant and rider, then
     * an admin. A rider is assigned from READY on; before that, and for the cancelled order, the
     * rider does not see it.
     */
    @ParameterizedTest(name = "{0} to {1}")
    @CsvSource({
        "PLACED, PLACED,             200, 403, 404, 403",
        "PLACED, ACCEPTED,           409, 409, 404, 409",
        "PLACED, READY,              409, 409, 404, 409",
        "PLACED, PICKED_UP,          409, 409, 404, 409",
        "PLACED, DELIVERED,          409, 409, 404, 409",
        "PLACED, CANCELLED,          200, 200, 404, 200",
        "PLACED, DELIVERY_FAILED,    409, 409, 404, 409",
        "ACCEPTED, PLACED,           409, 409, 404, 409",
        "ACCEPTED, ACCEPTED,         403, 200, 404, 200",
        "ACCEPTED, READY,            403, 200, 404, 200",
        "ACCEPTED, PICKED_UP,        409, 409, 404, 409",
        "ACCEPTED, DELIVERED,        409, 409, 404, 409",
        "ACCEPTED, CANCELLED,        200, 200, 404, 200",
        "ACCEPTED, DELIVERY_FAILED,  409, 409, 404, 409",
        "READY, PLACED,              409, 409, 409, 409",
        "READY, ACCEPTED,            409, 409, 409, 409",
        "READY, READY,               403, 200, 403, 200",
        "READY, PICKED_UP,           403, 403, 200, 200",
        "READY, DELIVERED,           409, 409, 409, 409",
        "READY, CANCELLED,           403, 403, 403, 200",
        "READY, DELIVERY_FAILED,     409, 409, 409, 409",
        "PICKED_UP, PLACED,          409, 409, 409, 409",
        "PICKED_UP, ACCEPTED,        409, 409, 409, 409",
        "PICKED_UP, READY,           409, 409, 409, 409",
        "PICKED_UP, PICKED_UP,       403, 403, 200, 200",
        "PICKED_UP, DELIVERED,       403, 403, 200, 200",
        "PICKED_UP, CANCELLED,       409, 409, 409, 409",
        "PICKED_UP, DELIVERY_FAILED, 403, 403, 200, 200",
        "DELIVERED, PLACED,          409, 409, 409, 409",
        "DELIVERED, ACCEPTED,        409, 409, 409, 409",
        "DELIVERED, READY,           409, 409, 409, 409",
        "DELIVERED, PICKED_UP,       409, 409, 409, 409",
        "DELIVERED, DELIVERED,       403, 403, 200, 200",
        "DELIVERED, CANCELLED,       409, 409, 409, 409",
        "DELIVERED, DELIVERY_FAILED, 409, 409, 409, 409",
        "CANCELLED, PLACED,          409, 409, 404, 409",
        "CANCELLED, ACCEPTED,        409, 409, 404, 409",
        "CANCELLED, READY,           409, 409, 404, 409",
        "CANCELLED, PICKED_UP,       409, 409, 404, 409",
        "CANCELLED, DELIVERED,       409, 409, 404, 409",
        "CANCELLED, CANCELLED,       200, 200, 404, 200",
        "CANCELLED, DELIVERY_FAILED, 409, 409, 404, 409",
        "DELIVERY_FAILED, PLACED,          409, 409, 409, 409",
        "DELIVERY_FAILED, ACCEPTED,        409, 409, 409, 409",
        "DELIVERY_FAILED, READY,           409, 409, 409, 409",
        "DELIVERY_FAILED, PICKED_UP,       409, 409, 409, 409",
        "DELIVERY_FAILED, DELIVERED,       409, 409, 409, 409",
        "DELIVERY_FAILED, CANCELLED,       409, 409, 409, 409",
        "DELIVERY_FAILED, DELIVERY_FAILED, 403, 403, 200, 200"
    })
    void onlyTheRightCallerMakesALegalChange(
            OrderStatus from, OrderStatus to, int customer, int restaurant, int rider, int admin) {
        Map<User, Integer> expected = new LinkedHashMap<>();
        expected.put(orders.customer, customer);
        expected.put(orders.restaurant, restaurant);
        expected.put(orders.rider, rider);
        expected.put(orders.admin, admin);
        expected.put(users.createComplete(Role.CUSTOMER), 404);
        expected.put(users.createComplete(Role.RESTAURANT), 404);
        expected.put(users.createComplete(Role.RIDER), 404);

        SoftAssertions softly = new SoftAssertions();
        expected.forEach((caller, status) -> {
            UUID order = orders.orderWith(from);
            softly.assertThat(
                            statusOf(orders.changeStatus(caller, order, "'status': '" + to + "'")))
                    .isEqualTo(status);
            boolean changed = status == 200 && from != to;
            softly.assertThat(orders.status(order)).isEqualTo((changed ? to : from).name());
            softly.assertThat(orders.events(order))
                    .isEqualTo(
                            changed ? List.of(from + ">" + to + " by " + caller.id()) : List.of());
        });
        softly.assertAll();
    }

    @Test
    void onlyThePartiesOfTheOrderMayReadIt() {
        UUID order = orders.orderWith(OrderStatus.READY);
        for (User party : List.of(orders.customer, orders.restaurant, orders.rider, orders.admin)) {
            orders.get(party, order)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.id")
                    .isEqualTo(order.toString());
        }
        for (Role role : List.of(Role.CUSTOMER, Role.RESTAURANT, Role.RIDER)) {
            assertThat(statusOf(orders.get(users.createComplete(role), order))).isEqualTo(404);
        }
        assertThat(statusOf(orders.get(orders.admin, UUID.randomUUID()))).isEqualTo(404);
    }

    @Test
    void namesTheProblem() {
        UUID placed = orders.orderWith(OrderStatus.PLACED);
        expectCode(
                orders.changeStatus(orders.admin, placed, "'status': 'ACCEPTED'"),
                "ORDER_NOT_PAID");
        expectCode(
                orders.changeStatus(orders.admin, placed, "'status': 'READY'"),
                "ILLEGAL_TRANSITION");
        expectCode(
                orders.changeStatus(orders.admin, placed, "'status': 'EATEN'"),
                "MALFORMED_REQUEST");
        expectCode(orders.changeStatus(orders.admin, placed, ""), "VALIDATION_FAILED");
        client.get()
                .uri("/api/orders/not-a-uuid")
                .header("Authorization", "Bearer " + orders.admin.token())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void pickupNeedsARider() {
        UUID order = orders.orderWith(OrderStatus.READY);
        jdbc.sql("UPDATE orders SET rider_id = NULL WHERE id = :id").param("id", order).update();
        expectCode(
                orders.changeStatus(orders.admin, order, "'status': 'PICKED_UP'"),
                "ILLEGAL_TRANSITION");
    }

    @Test
    void paymentAcceptsAPlacedOrderOnce() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertThat(service.acceptPaid(order)).isTrue();
        assertThat(service.acceptPaid(order)).isFalse();
        assertThat(orders.status(order)).isEqualTo("ACCEPTED");
        assertThat(orders.events(order)).containsExactly("PLACED>ACCEPTED by system");

        UUID cancelled = orders.orderWith(OrderStatus.CANCELLED);
        assertThat(service.acceptPaid(cancelled)).isFalse();
        assertThat(orders.status(cancelled)).isEqualTo("CANCELLED");
    }

    @Test
    void storesTheReasonAndWhoBearsTheLoss() {
        UUID byCustomer = orders.orderWith(OrderStatus.ACCEPTED);
        expectEnd(orders.customer, byCustomer, "CANCELLED", "CHANGED_MIND", "CHANGED_MIND", false);
        // A repeat keeps the first reason.
        expectEnd(orders.admin, byCustomer, "CANCELLED", "OTHER", "CHANGED_MIND", false);

        expectEnd(
                orders.restaurant,
                orders.orderWith(OrderStatus.ACCEPTED),
                "CANCELLED",
                "we ran out of rice",
                "OTHER",
                true);
        expectEnd(
                orders.rider,
                orders.orderWith(OrderStatus.PICKED_UP),
                "DELIVERY_FAILED",
                "CUSTOMER_UNREACHABLE",
                "CUSTOMER_UNREACHABLE",
                false);
        orders.changeStatus(
                        orders.admin, orders.orderWith(OrderStatus.READY), "'status': 'CANCELLED'")
                .expectBody()
                .jsonPath("$.reason")
                .isEqualTo("NOT_GIVEN")
                .jsonPath("$.refund_due")
                .isEqualTo(true);
    }

    @Test
    void anOrderThatGoesOnHasNoReason() {
        UUID order = orders.orderWith(OrderStatus.ACCEPTED);
        orders.changeStatus(orders.restaurant, order, "'status': 'READY', 'reason': 'OTHER'")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reason")
                .isEqualTo(null);
    }

    /**
     * The first request stops at the event table, which the test has locked, and so keeps the order
     * locked. The second must wait for it and then judge the new status.
     */
    @ParameterizedTest(name = "{0} before {1}: {2}")
    @CsvSource({"CANCELLED, READY, 409", "READY, CANCELLED, 403", "READY, READY, 200"})
    void theSecondOfTwoParallelChangesSeesTheFirst(String first, String second, int expected)
            throws Exception {
        UUID order = orders.orderWith(OrderStatus.ACCEPTED);
        try (Connection other = dataSource.getConnection();
                Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("LOCK TABLE order_events IN SHARE MODE");

            CompletableFuture<Integer> winner = changeLater(orders.restaurant, order, first);
            BlockedStatement.await(jdbc, "INSERT INTO order_events");
            CompletableFuture<Integer> loser = changeLater(orders.restaurant, order, second);
            BlockedStatement.await(jdbc, LOCKING_READ);
            other.commit();
            other.setAutoCommit(true);

            assertThat(winner.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(loser.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
        }
        assertThat(orders.status(order)).isEqualTo(first);
        assertThat(orders.events(order)).hasSize(1);
    }

    @Test
    void failureHalfwayLeavesTheOrderUnchanged() {
        UUID order = orders.orderWith(OrderStatus.ACCEPTED);
        try (BrokenTable _ = new BrokenTable(jdbc, "order_events")) {
            assertThat(statusOf(orders.changeStatus(orders.restaurant, order, "'status': 'READY'")))
                    .isEqualTo(500);
        }
        assertThat(orders.status(order)).isEqualTo("ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "READY"})
    void aBlockedOrderAnswersBusyInsteadOfWaitingForEver(String target) throws Exception {
        UUID order = orders.orderWith(OrderStatus.ACCEPTED);
        try (Connection other = dataSource.getConnection();
                Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("SELECT FROM orders WHERE id = '" + order + "' FOR UPDATE");
            orders.changeStatus(orders.restaurant, order, "'status': '" + target + "'")
                    .expectStatus()
                    .isEqualTo(503)
                    .expectHeader()
                    .valueEquals("Retry-After", "1")
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo("BUSY");
            other.rollback();
            other.setAutoCommit(true);
        }
        assertThat(orders.status(order)).isEqualTo("ACCEPTED");
    }

    private CompletableFuture<Integer> changeLater(User caller, UUID order, String status) {
        return CompletableFuture.supplyAsync(
                () -> statusOf(orders.changeStatus(caller, order, "'status': '" + status + "'")));
    }

    private void expectEnd(
            User caller,
            UUID order,
            String status,
            String reason,
            String storedReason,
            boolean refundDue) {
        orders.changeStatus(caller, order, "'status': '" + status + "', 'reason': '" + reason + "'")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(status)
                .jsonPath("$.reason")
                .isEqualTo(storedReason)
                .jsonPath("$.refund_due")
                .isEqualTo(refundDue);
    }

    private static void expectCode(RestTestClient.ResponseSpec response, String code) {
        response.expectBody().jsonPath("$.code").isEqualTo(code);
    }
}
