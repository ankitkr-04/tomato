package com.indiaai.tomato.limits;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.auth.TokenService;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.TestOrders;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/**
 * An application of its own with small limits, so that a test can reach them. A free place comes
 * back after an hour, so a slow test run changes nothing.
 */
@ApiTest
@TestPropertySource(
        properties = {
            "tomato.limits.user.requests=1",
            "tomato.limits.user.per=1h",
            "tomato.limits.user.burst=4",
            "tomato.limits.question.requests=1",
            "tomato.limits.question.per=1h",
            "tomato.limits.question.burst=2",
            // Streams get their events here, so that one can end by itself.
            "tomato.tracking.refresh-every=50ms"
        })
class RateLimitTests {

    private static final int BURST = 4;

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;
    @Autowired private TokenService tokens;

    private TestOrders orders;
    private User customer;

    @BeforeEach
    void createUsers() {
        orders = new TestOrders(client, jdbc, users);
        customer = orders.customer;
    }

    @Test
    void oneMoreThanTheBurstGets429AndTheWait() {
        useUp(customer, BURST);

        RestTestClient.ResponseSpec refused = me(customer);

        String wait =
                refused.expectStatus()
                        .isEqualTo(429)
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .expectBody()
                        .jsonPath("$.code")
                        .isEqualTo("TOO_MANY_REQUESTS")
                        .returnResult()
                        .getResponseHeaders()
                        .getFirst(HttpHeaders.RETRY_AFTER);
        assertThat(Integer.parseInt(wait)).isBetween(3500, 3600);
        me(orders.restaurant).expectStatus().isOk();
    }

    /** Otherwise a client could log in again and again to get around the limit. */
    @Test
    void aNewTokenOfTheSameUserDoesNotHelp() {
        useUp(customer, BURST);

        String token = tokens.issue(customer.id(), Role.CUSTOMER).value();

        me(new User(customer.id(), token)).expectStatus().isEqualTo(429);
    }

    @Test
    void aRefusedOrderIsNotCreated() {
        useUp(customer, BURST);

        orders.create(customer, "key", "'restaurant_id': '" + orders.restaurant.id() + "'")
                .expectStatus()
                .isEqualTo(429);

        assertThat(
                        jdbc.sql("SELECT count(*) FROM orders WHERE customer_id = :id")
                                .param("id", customer.id())
                                .query(Integer.class)
                                .single())
                .isZero();
    }

    /** The restaurant asks, because creating the order counts for the customer. */
    @Test
    void questionsHaveALimitOfTheirOwn() {
        User restaurant = orders.restaurant;
        JsonNode created =
                orders.create(customer, "key", "'restaurant_id': '" + restaurant.id() + "'")
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody();
        UUID order = UUID.fromString(created.path("id").asString());
        ask(restaurant, order).expectStatus().isOk();
        ask(restaurant, order).expectStatus().isOk();

        ask(restaurant, order).expectStatus().isEqualTo(429);

        me(restaurant).expectStatus().isOk();
        me(restaurant).expectStatus().isEqualTo(429);
    }

    /** The server handles the end of a stream like a second request. */
    @Test
    void aStreamCountsOnceAlsoWhenItEnds() {
        UUID order = orders.orderWith(OrderStatus.DELIVERED);
        String events =
                client.get()
                        .uri("/api/orders/" + order + "/track")
                        .header("Authorization", "Bearer " + customer.token())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();
        assertThat(events).contains("DELIVERED");

        useUp(customer, BURST - 1);

        me(customer).expectStatus().isEqualTo(429);
    }

    @Test
    void openRoutesAndRequestsWithoutAValidTokenAreNotCounted() {
        for (int request = 0; request < 3 * BURST; request++) {
            client.get().uri("/actuator/health").exchange().expectStatus().isOk();
            client.get().uri("/api/me").exchange().expectStatus().isUnauthorized();
            client.post()
                    .uri("/api/payments/webhook")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{}")
                    .exchange()
                    .expectStatus()
                    .isUnauthorized();
            client.post()
                    .uri("/api/eval/actors")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{}")
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }

    private void useUp(User user, int requests) {
        for (int request = 0; request < requests; request++) {
            me(user).expectStatus().isOk();
        }
    }

    private RestTestClient.ResponseSpec me(User user) {
        return client.get()
                .uri("/api/me")
                .header("Authorization", "Bearer " + user.token())
                .exchange();
    }

    private RestTestClient.ResponseSpec ask(User user, UUID order) {
        return client.post()
                .uri("/api/support/ask")
                .header("Authorization", "Bearer " + user.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("question", "Where is my order?", "order_id", order))
                .exchange();
    }
}
