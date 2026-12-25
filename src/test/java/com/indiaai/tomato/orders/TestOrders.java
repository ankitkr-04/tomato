package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** One customer, restaurant, rider and admin, and orders between them in any status. */
public class TestOrders {

    public final User customer;
    public final User restaurant;
    public final User rider;
    public final User admin;

    private final RestTestClient client;
    private final JdbcClient jdbc;

    public TestOrders(RestTestClient client, JdbcClient jdbc, TestUsers users) {
        this.client = client;
        this.jdbc = jdbc;
        customer = users.createComplete(Role.CUSTOMER);
        restaurant = users.createComplete(Role.RESTAURANT);
        rider = users.createComplete(Role.RIDER);
        admin = users.createComplete(Role.ADMIN);
    }

    /** Walks the legal path in SQL. From READY on the order has its rider. */
    public UUID orderWith(OrderStatus status) {
        UUID id =
                jdbc.sql(
                                """
                                INSERT INTO orders (customer_id, restaurant_id, total, lat, lng, idempotency_key, request)
                                VALUES (:customer, :restaurant, 250, 12.9, 77.6, :key, '{}')
                                RETURNING id
                                """)
                        .param("customer", customer.id())
                        .param("restaurant", restaurant.id())
                        .param("key", UUID.randomUUID().toString())
                        .query(UUID.class)
                        .single();
        List<String> path =
                switch (status) {
                    case PLACED -> List.of();
                    case ACCEPTED -> List.of("ACCEPTED");
                    case READY -> List.of("ACCEPTED", "READY");
                    case PICKED_UP -> List.of("ACCEPTED", "READY", "PICKED_UP");
                    case DELIVERED -> List.of("ACCEPTED", "READY", "PICKED_UP", "DELIVERED");
                    case CANCELLED -> List.of("CANCELLED");
                    case DELIVERY_FAILED ->
                            List.of("ACCEPTED", "READY", "PICKED_UP", "DELIVERY_FAILED");
                };
        for (String step : path) {
            boolean endsEarly = step.equals("CANCELLED") || step.equals("DELIVERY_FAILED");
            jdbc.sql(
                            """
                            UPDATE orders SET status = :step, reason = :reason,
                                rider_id = CASE WHEN :step = 'READY' THEN :rider ELSE rider_id END
                            WHERE id = :id
                            """)
                    .param("step", step)
                    .param("reason", endsEarly ? "OTHER" : null)
                    .param("rider", rider.id())
                    .param("id", id)
                    .update();
        }
        return id;
    }

    public void makeOld(UUID order, Duration age) {
        jdbc.sql(
                        "UPDATE orders SET created_at = now() - make_interval(secs => :seconds) WHERE id = :id")
                .param("seconds", age.toSeconds())
                .param("id", order)
                .update();
    }

    /** What the application does once a minute, with the default of one hour. */
    public void cancelUnpaid() {
        cancelUnpaid(Duration.ofHours(1));
    }

    void cancelUnpaid(Duration unpaidFor) {
        new UnpaidOrders(
                        new OrderRepository(jdbc),
                        new OrderProperties(BigDecimal.TEN, unpaidFor, Duration.ofMinutes(1)))
                .cancelOld();
    }

    /** The rider of all tests would otherwise carry their orders too, and bring them first. */
    public void takeOldOrdersFromTheRider() {
        jdbc.sql(
                        "UPDATE orders SET status = 'DELIVERED' WHERE rider_id = :rider AND status = 'PICKED_UP'")
                .param("rider", rider.id())
                .update();
        jdbc.sql("UPDATE orders SET rider_id = NULL WHERE rider_id = :rider AND status = 'READY'")
                .param("rider", rider.id())
                .update();
    }

    public RestTestClient.ResponseSpec changeStatus(User caller, UUID order, String fields) {
        return post("/api/orders/" + order + "/status", caller, null, fields);
    }

    public RestTestClient.ResponseSpec create(User caller, String key, String fields) {
        return post("/api/orders", caller, key, fields);
    }

    public RestTestClient.ResponseSpec get(User caller, UUID order) {
        return client.get()
                .uri("/api/orders/" + order)
                .header("Authorization", "Bearer " + caller.token())
                .exchange();
    }

    private RestTestClient.ResponseSpec post(String path, User caller, String key, String fields) {
        RestTestClient.RequestBodySpec request =
                client.post().uri(path).header("Authorization", "Bearer " + caller.token());
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return request.contentType(MediaType.APPLICATION_JSON)
                .body("{" + fields.replace('\'', '"') + "}")
                .exchange();
    }

    public static int statusOf(RestTestClient.ResponseSpec response) {
        return response.returnResult().getStatus().value();
    }

    public String status(UUID order) {
        return jdbc.sql("SELECT status FROM orders WHERE id = :id")
                .param("id", order)
                .query(String.class)
                .single();
    }

    /** Each event as "from>to by actor", oldest first. */
    public List<String> events(UUID order) {
        return jdbc.sql(
                        """
                        SELECT concat(from_status, '>', to_status, ' by ', coalesce(actor_id::text, 'system'))
                        FROM order_events WHERE order_id = :id ORDER BY number
                        """)
                .param("id", order)
                .query(String.class)
                .list();
    }
}
