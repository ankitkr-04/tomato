package com.indiaai.tomato.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.TestOrders;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Riders at a chosen distance from the restaurant, orders that are ready, and a clock to turn. */
@TestComponent
class TestDispatch {

    private static final double METRES_PER_DEGREE = 111_195;
    private static final int MORE_STEPS_THAN_ANY_TEST_NEEDS = 500;

    private final RestTestClient client;
    private final JdbcClient jdbc;
    private final TestUsers users;
    private final LocationStore locations;
    private final Dispatcher dispatcher;

    TestOrders orders;

    TestDispatch(
            RestTestClient client,
            JdbcClient jdbc,
            TestUsers users,
            LocationStore locations,
            Dispatcher dispatcher) {
        this.client = client;
        this.jdbc = jdbc;
        this.users = users;
        this.locations = locations;
        this.dispatcher = dispatcher;
    }

    /** Other tests leave orders and riders in the same city. */
    void startFresh() {
        jdbc.sql("DELETE FROM dispatch_jobs").update();
        jdbc.sql("DELETE FROM rider_locations").update();
        orders = new TestOrders(client, jdbc, users);
    }

    User riderAt(double metres) {
        User rider = users.createComplete(Role.RIDER);
        ping(rider, metres);
        return rider;
    }

    void ping(User rider, double metres) {
        GeoPoint restaurant = TestUsers.POSITION;
        locations.store(
                rider.id(),
                new GeoPoint(restaurant.lat() + metres / METRES_PER_DEGREE, restaurant.lng()),
                null);
    }

    UUID readyOrder() {
        UUID order = orders.orderWith(OrderStatus.ACCEPTED);
        change(orders.restaurant, order, "READY", 200);
        return order;
    }

    /** An order for a customer who lives this far north of the restaurant, or south if negative. */
    UUID readyOrder(double customerKm) {
        return readyOrder(north(customerKm));
    }

    UUID readyOrder(GeoPoint customer) {
        UUID order = orders.orderWith(OrderStatus.ACCEPTED);
        jdbc.sql("UPDATE orders SET lat = :lat, lng = :lng WHERE id = :id")
                .param("lat", customer.lat())
                .param("lng", customer.lng())
                .param("id", order)
                .update();
        change(orders.restaurant, order, "READY", 200);
        return order;
    }

    static GeoPoint north(double km) {
        GeoPoint restaurant = TestUsers.POSITION;
        return new GeoPoint(restaurant.lat() + km * 1000 / METRES_PER_DEGREE, restaurant.lng());
    }

    /** Fails when somebody else is nearer, or was chosen because of the route. */
    UUID acceptedOrder(User rider, GeoPoint customer) {
        UUID order = readyOrder(customer);
        runDueSteps();
        accept(rider, rider.id(), lastOffer(order)).expectStatus().isOk();
        return order;
    }

    /** Empty when the rider was the nearest one. */
    Optional<UUID> pairedWith(UUID order) {
        return jdbc.sql("SELECT paired_with FROM offers WHERE id = :offer")
                .param("offer", lastOffer(order))
                .query(UUID.class)
                .optional();
    }

    void setCapacity(User rider, int capacity) {
        jdbc.sql("UPDATE riders SET capacity = :capacity WHERE id = :id")
                .param("capacity", capacity)
                .param("id", rider.id())
                .update();
    }

    void change(User caller, UUID order, String status, int expected) {
        assertThat(
                        TestOrders.statusOf(
                                orders.changeStatus(caller, order, "'status': '" + status + "'")))
                .isEqualTo(expected);
    }

    /** Does everything that is due now. */
    void runDueSteps() {
        int steps = 0;
        while (dispatcher.runNextStep()) {
            assertThat(++steps).as("steps").isLessThan(MORE_STEPS_THAN_ANY_TEST_NEEDS);
        }
    }

    RestTestClient.ResponseSpec list(User caller, UUID rider) {
        return client.get()
                .uri("/api/riders/" + rider + "/offers")
                .header("Authorization", "Bearer " + caller.token())
                .exchange();
    }

    RestTestClient.ResponseSpec accept(User caller, UUID rider, UUID offer) {
        return client.post()
                .uri("/api/riders/" + rider + "/offers/" + offer + "/accept")
                .header("Authorization", "Bearer " + caller.token())
                .exchange();
    }

    /** The orders that a rider sees as offered, asked over HTTP. */
    List<UUID> offeredTo(User rider) {
        return list(rider, rider.id())
                .expectStatus()
                .isOk()
                .expectBody(OfferController.OffersResponse.class)
                .returnResult()
                .getResponseBody()
                .offers()
                .stream()
                .map(OfferRepository.OpenOffer::orderId)
                .toList();
    }

    UUID lastOffer(UUID order) {
        return jdbc.sql("SELECT id FROM offers WHERE order_id = :order ORDER BY id DESC LIMIT 1")
                .param("order", order)
                .query(UUID.class)
                .single();
    }

    /** All offers of an order as "status", oldest first. */
    List<String> offerStatuses(UUID order) {
        return jdbc.sql("SELECT status FROM offers WHERE order_id = :order ORDER BY id")
                .param("order", order)
                .query(String.class)
                .list();
    }

    int load(User rider) {
        return jdbc.sql("SELECT load FROM riders WHERE id = :id")
                .param("id", rider.id())
                .query(Integer.class)
                .single();
    }

    boolean hasJob(UUID order) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM dispatch_jobs WHERE order_id = :order)")
                .param("order", order)
                .query(Boolean.class)
                .single();
    }

    /** As if everything about this order had happened earlier. Positions of riders stay fresh. */
    void letPass(UUID order, int seconds) {
        jdbc.sql(
                        """
                        UPDATE offers
                        SET created_at = created_at - make_interval(secs => :seconds),
                            expires_at = expires_at - make_interval(secs => :seconds),
                            ended_at = ended_at - make_interval(secs => :seconds)
                        WHERE order_id = :order
                        """)
                .param("seconds", seconds)
                .param("order", order)
                .update();
        jdbc.sql(
                        """
                        UPDATE dispatch_jobs
                        SET ready_since = ready_since - make_interval(secs => :seconds),
                            due_at = due_at - make_interval(secs => :seconds)
                        WHERE order_id = :order
                        """)
                .param("seconds", seconds)
                .param("order", order)
                .update();
    }
}
