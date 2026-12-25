package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.testing.ApiTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Runs with the fixed text only, like an application without a key. */
@ApiTest
@Import(TestSupport.class)
class DelaysTests {

    @Autowired private TestSupport support;
    @Autowired private JdbcClient jdbc;

    /** The list has all orders, also those of other tests. */
    @BeforeEach
    void removeOtherOrders() {
        jdbc.sql("TRUNCATE order_events, payment_events, offers, dispatch_jobs, orders").update();
    }

    @Test
    void listsWhatIsHeldUpNowWithTheReason() {
        UUID kitchen = support.order(OrderStatus.ACCEPTED, 100, 99);
        UUID noRider = support.order(OrderStatus.READY, 80, 79, 65);
        support.withoutRider(noRider);
        UUID unpaid = support.order(OrderStatus.PLACED, 6);
        support.order(OrderStatus.PLACED, 4);
        support.order(OrderStatus.ACCEPTED, 5, 4);
        support.order(OrderStatus.DELIVERED, 200, 199, 100, 90, 10);
        support.order(OrderStatus.CANCELLED, 200, 100);

        JsonNode delays = delays();

        assertThat(delays.path("total").asInt()).isEqualTo(3);
        assertThat(delays.path("truncated").asBoolean()).isFalse();
        assertThat(delays.path("orders").findValuesAsString("order_id"))
                .as("the latest first")
                .containsExactly(kitchen.toString(), noRider.toString(), unpaid.toString());
        assertThat(delays.path("orders").findValuesAsString("reason"))
                .containsExactly("KITCHEN_SLOW", "NO_RIDER_YET", "WAITING_FOR_PAYMENT");
        assertThat(delays.at("/by_reason/KITCHEN_SLOW").asInt()).isEqualTo(1);
        assertThat(delays.at("/orders/2/minutes_late").asInt()).isZero();
    }

    /** The same order in the list and in an answer must have the same reason and minutes. */
    @Test
    void agreesWithTheAnswerToACustomer() {
        UUID order = support.order(OrderStatus.PICKED_UP, 100, 99, 40, 30);

        JsonNode listed = delays().at("/orders/0");
        JsonNode answer = support.ask(support.customer, "Why is it late?", order);

        assertThat(answer.path("answered_by").asString()).isEqualTo("TEMPLATE");
        assertThat(answer.at("/facts/delay/reason")).isEqualTo(listed.path("reason"));
        // Without a position the order gets later every second, also between these two requests.
        assertThat(
                        answer.at("/facts/delay/minutes_late").asInt()
                                - listed.path("minutes_late").asInt())
                .isBetween(0, 1);
    }

    @Test
    void anEmptyListIsNoError() {
        assertThat(delays().path("orders").isEmpty()).isTrue();
    }

    @Test
    void looksAtTheOldestThousandOrders() {
        jdbc.sql(
                        """
                        WITH placed AS (
                            INSERT INTO orders (customer_id, restaurant_id, total, lat, lng, idempotency_key, request)
                            SELECT :customer, :restaurant, 250, 12.9, 77.6, 'many-' || number, '{}'
                            FROM generate_series(1, 1001) AS number
                            RETURNING id)
                        INSERT INTO order_events (order_id, to_status, created_at)
                        SELECT id, 'PLACED', now() - interval '1 hour' FROM placed
                        """)
                .param("customer", support.customer.id())
                .param("restaurant", support.orders.restaurant.id())
                .update();

        JsonNode delays = delays();

        assertThat(delays.path("total").asInt()).isEqualTo(1000);
        assertThat(delays.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void onlyAdminsSeeIt() {
        support.delays(support.customer).expectStatus().isForbidden();
        support.delays(support.orders.restaurant).expectStatus().isForbidden();
        support.delays(support.orders.rider).expectStatus().isForbidden();
    }

    private JsonNode delays() {
        return support.delays(support.orders.admin)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
    }
}
