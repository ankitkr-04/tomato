package com.indiaai.tomato.support;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.TestOrders;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Orders whose steps happened at chosen moments, and questions about them. */
@TestComponent
class TestSupport {

    final TestOrders orders;
    final User customer;

    private final RestTestClient client;
    private final JdbcClient jdbc;
    private final TestUsers users;
    private final LocationStore locations;

    TestSupport(RestTestClient client, JdbcClient jdbc, TestUsers users, LocationStore locations) {
        this.client = client;
        this.jdbc = jdbc;
        this.users = users;
        this.locations = locations;
        orders = new TestOrders(client, jdbc, users);
        customer = orders.customer;
    }

    User stranger() {
        return users.createComplete(Role.CUSTOMER);
    }

    /** The customer of all tests would otherwise still have unfinished orders of other tests. */
    void endOldOrders() {
        jdbc.sql(
                        """
                        UPDATE orders SET status = CASE status WHEN 'PICKED_UP' THEN 'DELIVERED' ELSE 'CANCELLED' END,
                            reason = CASE status WHEN 'PICKED_UP' THEN NULL ELSE 'OTHER' END
                        WHERE customer_id = :customer AND status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP')
                        """)
                .param("customer", customer.id())
                .update();
    }

    void cancelUnpaid() {
        orders.cancelUnpaid();
    }

    /**
     * An order with its whole history. Each number says how many minutes ago the order got one
     * status after the other. From READY on it has a rider, who accepted at the same moment.
     */
    UUID order(OrderStatus status, int... minutesAgo) {
        UUID order = orders.orderWith(status);
        List<String> path =
                switch (status) {
                    case PLACED -> List.of("PLACED");
                    case ACCEPTED -> List.of("PLACED", "ACCEPTED");
                    case READY -> List.of("PLACED", "ACCEPTED", "READY");
                    case PICKED_UP -> List.of("PLACED", "ACCEPTED", "READY", "PICKED_UP");
                    case DELIVERED ->
                            List.of("PLACED", "ACCEPTED", "READY", "PICKED_UP", "DELIVERED");
                    case CANCELLED -> List.of("PLACED", "CANCELLED");
                    case DELIVERY_FAILED ->
                            List.of("PLACED", "ACCEPTED", "READY", "PICKED_UP", "DELIVERY_FAILED");
                };
        for (int i = 0; i < path.size(); i++) {
            jdbc.sql(
                            """
                            INSERT INTO order_events (order_id, to_status, created_at)
                            VALUES (:order, :step, now() - make_interval(mins => :ago))
                            """)
                    .param("order", order)
                    .param("step", path.get(i))
                    .param("ago", minutesAgo[i])
                    .update();
        }
        jdbc.sql(
                        "UPDATE orders SET created_at = now() - make_interval(mins => :ago) WHERE id = :order")
                .param("order", order)
                .param("ago", minutesAgo[0])
                .update();
        if (path.contains("ACCEPTED")) {
            jdbc.sql(
                            """
                            INSERT INTO payment_events (event_id, order_id, amount, result, signature, received_at)
                            VALUES (:event, :order, 250, 'ACCEPTED', repeat('a', 64), now() - make_interval(mins => :ago))
                            """)
                    .param("event", UUID.randomUUID().toString())
                    .param("order", order)
                    .param("ago", minutesAgo[1])
                    .update();
        }
        if (path.contains("READY")) {
            offer(order, orders.rider, "ACCEPTED", minutesAgo[2]);
        }
        return order;
    }

    void offer(UUID order, User rider, String status, int minutesAgo) {
        jdbc.sql(
                        """
                        INSERT INTO offers (order_id, rider_id, status, created_at, expires_at, accepted_at, ended_at)
                        SELECT :order, :rider, :status, time, time + interval '30 s',
                               CASE WHEN :status = 'ACCEPTED' THEN time END,
                               CASE WHEN :status = 'EXPIRED' THEN time + interval '30 s' END
                        FROM (SELECT now() - make_interval(mins => :ago) AS time)
                        """)
                .param("order", order)
                .param("rider", rider.id())
                .param("status", status)
                .param("ago", minutesAgo)
                .update();
    }

    /** As if the rider had never accepted. */
    void withoutRider(UUID order) {
        jdbc.sql("DELETE FROM offers WHERE order_id = :order").param("order", order).update();
        jdbc.sql("UPDATE orders SET rider_id = NULL WHERE id = :order")
                .param("order", order)
                .update();
    }

    /** 0.01 degrees are 1.1 km and a ride of 4.7 minutes. The customer lives at 12.9, 77.6. */
    void riderAt(double lat) {
        locations.store(orders.rider.id(), new GeoPoint(lat, 77.6), null);
    }

    RestTestClient.ResponseSpec post(User caller, Object body) {
        return client.post()
                .uri("/api/support/ask")
                .header("Authorization", "Bearer " + caller.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange();
    }

    JsonNode ask(User caller, String question, UUID orderOrNull) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("question", question);
        body.put("order_id", orderOrNull);
        return post(caller, JsonMapper.shared().writeValueAsString(body))
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
    }

    RestTestClient.ResponseSpec delays(User caller) {
        return client.get()
                .uri("/api/support/delays")
                .header("Authorization", "Bearer " + caller.token())
                .exchange();
    }
}
