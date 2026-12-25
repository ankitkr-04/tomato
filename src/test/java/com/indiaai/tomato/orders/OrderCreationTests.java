package com.indiaai.tomato.orders;

import static com.indiaai.tomato.orders.TestOrders.statusOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.BlockedStatement;
import com.indiaai.tomato.testing.BrokenTable;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ApiTest
class OrderCreationTests {

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;
    @Autowired private DataSource dataSource;

    private TestOrders orders;
    private String restaurant;

    @BeforeEach
    void createUsers() {
        orders = new TestOrders(client, jdbc, users);
        restaurant = "'restaurant_id': '" + orders.restaurant.id() + "'";
    }

    @Test
    void returnsTheWholeOrderAndLogsOneEvent() {
        EntityExchangeResult<String> result =
                orders.create(
                                orders.customer,
                                "key",
                                restaurant
                                        + ", 'total': 250.5, 'location': {'lat': 12.97, 'lng': 77.59}, 'items': [1]")
                        .expectStatus()
                        .isCreated()
                        .expectBody(String.class)
                        .returnResult();

        JsonNode order = json(result);
        assertThat(order.propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "status",
                        "total",
                        "customer_id",
                        "restaurant_id",
                        "restaurant_location",
                        "rider_id",
                        "location",
                        "reason",
                        "refund_due",
                        "created_at",
                        "updated_at");
        assertThat(order.path("status").stringValue()).isEqualTo("PLACED");
        assertThat(result.getResponseBody()).contains("\"total\":250.50");
        assertThat(order.path("customer_id").stringValue())
                .isEqualTo(orders.customer.id().toString());
        assertThat(order.path("rider_id").isNull()).isTrue();
        assertThat(order.path("location").path("lat").doubleValue()).isEqualTo(12.97);
        assertThat(order.path("restaurant_location")).hasToString("{\"lat\":12.95,\"lng\":77.61}");
        assertThat(order.path("created_at").stringValue()).matches("20\\d\\d-.*T.*Z");
        assertThat(orders.events(id(order))).containsExactly(">PLACED by " + orders.customer.id());
    }

    @Test
    void fillsInWhatIsMissing() {
        orders.create(orders.customer, "key", restaurant)
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.total")
                .isEqualTo(100.00)
                .jsonPath("$.location.lat")
                .isEqualTo(12.95)
                .jsonPath("$.location.lng")
                .isEqualTo(77.61);
    }

    @Test
    void acceptsAFlatPositionButPrefersLocation() {
        orders.create(orders.customer, "flat", restaurant + ", 'lat': 1.5, 'lng': 2.5")
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.location.lng")
                .isEqualTo(2.5);
        orders.create(
                        orders.customer,
                        "both",
                        restaurant + ", 'lat': 1, 'lng': 2, 'location': {'lat': 3, 'lng': 4}")
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.location.lat")
                .isEqualTo(3.0);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "total | 'total': 0",
                "total | 'total': -1",
                "total | 'total': 0.001",
                "total | 'total': 100000.01",
                "total | 'total': 1e400000",
                "location.lat | 'location': {'lat': 90.0001, 'lng': 1}",
                "location.lng | 'location': {'lat': 1}",
                "location.lng | 'lat': 1",
                "location.lat | 'lng': 1"
            })
    void namesTheFieldThatBreaksARule(String field, String fields) {
        expectInvalid(orders.create(orders.customer, "key", restaurant + ", " + fields), field);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "100000", "100000.00"})
    void acceptsTotalsAtTheLimit(String total) {
        orders.create(orders.customer, "key", restaurant + ", 'total': " + total)
                .expectStatus()
                .isCreated();
    }

    @Test
    void refusesAMissingOrUnknownRestaurant() {
        expectInvalid(orders.create(orders.customer, "key", "'total': 5"), "restaurant_id");
        expectInvalid(
                orders.create(
                        orders.customer, "key", "'restaurant_id': '" + UUID.randomUUID() + "'"),
                "restaurant_id");
        expectInvalid(
                orders.create(
                        orders.customer, "key", "'restaurant_id': '" + orders.customer.id() + "'"),
                "restaurant_id");
    }

    @Test
    void refusesAnOrderWithoutAnyPosition() {
        jdbc.sql("UPDATE customers SET lat = NULL, lng = NULL WHERE id = :id")
                .param("id", orders.customer.id())
                .update();
        expectInvalid(orders.create(orders.customer, "key", restaurant), "location");
    }

    @Test
    void checksTheKey() {
        expectInvalid(orders.create(orders.customer, null, restaurant), "Idempotency-Key");
        expectInvalid(orders.create(orders.customer, "", restaurant), "Idempotency-Key");
        expectInvalid(orders.create(orders.customer, "two words", restaurant), "Idempotency-Key");
        expectInvalid(
                orders.create(orders.customer, "k".repeat(201), restaurant), "Idempotency-Key");
        orders.create(orders.customer, "k".repeat(200), restaurant).expectStatus().isCreated();
    }

    @ParameterizedTest
    @ValueSource(strings = {"'note': '\\u0000'", "'note': 1e400000", "'total': 'many'"})
    void refusesJsonThatCannotBeStored(String fields) {
        orders.create(orders.customer, "key", restaurant + ", " + fields)
                .expectStatus()
                .isBadRequest()
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("MALFORMED_REQUEST");
        assertThat(ordersOf(orders.customer)).isZero();
    }

    @Test
    void repeatingTheRequestReturnsTheSameOrderAsItIsNow() {
        UUID first = created("key", restaurant + ", 'total': 250, 'items': [{'n': 1, 'm': 2}]");

        for (String same :
                List.of(
                        restaurant + ", 'total': 250, 'items': [{'n': 1, 'm': 2}]",
                        "'items':   [{'m': 2, 'n': 1}], 'total': 250.00, " + restaurant)) {
            JsonNode repeated =
                    json(
                            orders.create(orders.customer, "key", same)
                                    .expectStatus()
                                    .isOk()
                                    .expectBody(String.class)
                                    .returnResult());
            assertThat(id(repeated)).isEqualTo(first);
        }
        assertThat(orders.events(first)).hasSize(1);
        assertThat(ordersOf(orders.customer)).isEqualTo(1);

        orders.changeStatus(orders.customer, first, "'status': 'CANCELLED'").expectStatus().isOk();
        orders.create(
                        orders.customer,
                        "key",
                        restaurant + ", 'total': 250, 'items': [{'n': 1, 'm': 2}]")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("CANCELLED");
    }

    @Test
    void refusesAnotherBodyWithTheSameKey() {
        UUID first = created("key", restaurant + ", 'total': 250, 'items': [1]");

        expectKeyReused(restaurant + ", 'total': 251, 'items': [1]");
        expectKeyReused(restaurant + ", 'total': 250, 'items': [1.00000000000000001]");
        expectKeyReused(restaurant + ", 'total': 250");

        assertThat(ordersOf(orders.customer)).isEqualTo(1);
        assertThat(orders.events(first)).hasSize(1);
    }

    @Test
    void customersDoNotShareKeys() {
        User other = users.createComplete(Role.CUSTOMER);
        created("key", restaurant);
        orders.create(other, "key", restaurant).expectStatus().isCreated();
        assertThat(ordersOf(orders.customer)).isEqualTo(1);
        assertThat(ordersOf(other)).isEqualTo(1);
    }

    @ParameterizedTest(name = "first request {0}: status {2}")
    @CsvSource({"commits, true, 200", "commits, false, 422", "rolls back, true, 201"})
    void sameKeyAtTheSameMomentCreatesOneOrder(String end, boolean sameBody, int expected)
            throws Exception {
        String body = "{\"restaurant_id\": \"" + orders.restaurant.id() + "\"}";
        try (Connection other = dataSource.getConnection();
                PreparedStatement insert =
                        other.prepareStatement(
                                """
                                INSERT INTO orders (customer_id, restaurant_id, total, lat, lng, idempotency_key, request)
                                VALUES (?, ?, 100, 1, 1, 'key', ?::jsonb)
                                """)) {
            other.setAutoCommit(false);
            insert.setObject(1, orders.customer.id());
            insert.setObject(2, orders.restaurant.id());
            insert.setString(3, sameBody ? body : "{\"restaurant_id\": \"other\"}");
            insert.executeUpdate();

            CompletableFuture<Integer> request =
                    CompletableFuture.supplyAsync(
                            () -> statusOf(orders.create(orders.customer, "key", restaurant)));
            BlockedStatement.await(jdbc, "INSERT INTO orders");
            if (end.equals("commits")) {
                other.commit();
            } else {
                other.rollback();
            }
            other.setAutoCommit(true);

            assertThat(request.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
        }
        assertThat(ordersOf(orders.customer)).isEqualTo(1);
    }

    @Test
    void manyParallelRequestsCreateOneOrder() throws Exception {
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<EntityExchangeResult<String>>> answers = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                answers.add(
                        threads.submit(() -> {
                            start.await();
                            return orders.create(orders.customer, "key", restaurant)
                                    .expectBody(String.class)
                                    .returnResult();
                        }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            List<UUID> ids = new ArrayList<>();
            for (Future<EntityExchangeResult<String>> answer : answers) {
                statuses.add(answer.get(20, TimeUnit.SECONDS).getStatus().value());
                ids.add(id(json(answer.get())));
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 200, 200, 200, 200, 200, 200, 200);
            assertThat(ids).containsOnly(ids.getFirst());
            assertThat(orders.events(ids.getFirst())).hasSize(1);
        }
    }

    @Test
    void failureHalfwayLeavesNoOrderAndFreesTheKey() {
        try (BrokenTable _ = new BrokenTable(jdbc, "order_events")) {
            orders.create(orders.customer, "key", restaurant).expectStatus().isEqualTo(500);
        }
        assertThat(ordersOf(orders.customer)).isZero();
        orders.create(orders.customer, "key", restaurant).expectStatus().isCreated();
    }

    private UUID created(String key, String fields) {
        return id(
                json(
                        orders.create(orders.customer, key, fields)
                                .expectStatus()
                                .isCreated()
                                .expectBody(String.class)
                                .returnResult()));
    }

    private void expectKeyReused(String fields) {
        orders.create(orders.customer, "key", fields)
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    private static void expectInvalid(RestTestClient.ResponseSpec response, String field) {
        response.expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field")
                .isEqualTo(field);
    }

    private int ordersOf(User customer) {
        return jdbc.sql("SELECT count(*) FROM orders WHERE customer_id = :id")
                .param("id", customer.id())
                .query(Integer.class)
                .single();
    }

    private static JsonNode json(EntityExchangeResult<String> result) {
        return JsonMapper.shared().readTree(result.getResponseBody());
    }

    private static UUID id(JsonNode order) {
        return UUID.fromString(order.path("id").stringValue());
    }
}
