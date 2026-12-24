package com.indiaai.tomato.tracking;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderPayments;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.TestOrders;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.support.TestUsers;
import com.indiaai.tomato.support.TestUsers.User;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Orders with a history, and streams that watch them. */
@TestComponent
class TestTracking {

    final TestOrders orders;
    final User rider;

    private final JdbcClient jdbc;
    private final LocationStore locations;
    private final OrderPayments payments;
    private final TransactionTemplate transaction;
    private final Environment environment;

    TestTracking(
            RestTestClient client,
            JdbcClient jdbc,
            TestUsers users,
            LocationStore locations,
            OrderPayments payments,
            TransactionTemplate transaction,
            Environment environment) {
        this.jdbc = jdbc;
        this.locations = locations;
        this.payments = payments;
        this.transaction = transaction;
        this.environment = environment;
        orders = new TestOrders(client, jdbc, users);
        rider = orders.rider;
    }

    /** An order as the application leaves it: {@link TestOrders} does not write the event log. */
    UUID order(OrderStatus status) {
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
        for (String step : path) {
            jdbc.sql("INSERT INTO order_events (order_id, to_status) VALUES (:order, :step)")
                    .param("order", order)
                    .param("step", step)
                    .update();
        }
        return order;
    }

    TestStream watch(User caller, UUID order) throws IOException, InterruptedException {
        return new TestStream(port(), caller, order);
    }

    int port() {
        return environment.getRequiredProperty("local.server.port", Integer.class);
    }

    void ping(User rider, double lat) {
        locations.store(rider.id(), new GeoPoint(lat, 77.6), null);
    }

    void pay(UUID order) {
        transaction.executeWithoutResult(_ -> {
            payments.lock(order);
            payments.accept(order);
        });
    }

    void change(User caller, UUID order, String status) {
        orders.changeStatus(caller, order, "'status': '" + status + "'").expectStatus().isOk();
    }
}
