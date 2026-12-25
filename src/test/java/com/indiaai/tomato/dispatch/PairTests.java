package com.indiaai.tomato.dispatch;

import static com.indiaai.tomato.dispatch.TestDispatch.north;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.dispatch.DispatchProperties.Pairing;
import com.indiaai.tomato.orders.OrderAssignments;
import com.indiaai.tomato.riders.RiderPlaces;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import com.indiaai.tomato.tracking.Arrivals;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Who is asked in a surge. Mostly one rider is collecting an order for a customer 2 km to the
 * north, a rider without an order is nearer, and further customers live 3 km to the north.
 */
@ApiTest
@Import(TestDispatch.class)
class PairTests {

    private static final int OFFER_SECONDS = 30;

    private enum Hindrance {
        NONE,
        PICKED_UP,
        OTHER_RESTAURANT,
        NO_FREE_PLACE,
        OFFLINE,
        TWO_ORDERS,
        OPPOSITE_DIRECTION
    }

    @Autowired private TestDispatch dispatch;
    @Autowired private Dispatcher dispatcher;
    @Autowired private TestUsers users;
    @Autowired private JdbcClient jdbc;
    @Autowired private RestTestClient client;

    @Autowired private JobRepository jobs;
    @Autowired private OfferRepository offers;
    @Autowired private OrderAssignments orders;
    @Autowired private RiderPlaces places;
    @Autowired private SurgeReader surge;
    @Autowired private Arrivals arrivals;
    @Autowired private DispatchProperties properties;
    @Autowired private TransactionTemplate transaction;

    @BeforeEach
    void startFresh() {
        dispatch.startFresh();
    }

    @Test
    void withoutASurgeTheNearestRiderIsAsked() {
        User collecting = dispatch.riderAt(1000);
        dispatch.acceptedOrder(collecting, north(2));
        User free = dispatch.riderAt(100);

        // One order waits and one rider is free. Only more orders than riders are a surge.
        UUID order = dispatch.readyOrder(3);
        dispatch.runDueSteps();

        assertThat(dispatch.offeredTo(free)).containsExactly(order);
        assertThat(dispatch.pairedWith(order)).isEmpty();
    }

    @Test
    void inASurgeTheCollectingRiderIsAskedAlthoughAFreeOneIsNearer() {
        User collecting = dispatch.riderAt(1000);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        User free = dispatch.riderAt(100);

        UUID second = dispatch.readyOrder(3);
        UUID third = dispatch.readyOrder(3);
        dispatch.runDueSteps();

        dispatch.list(collecting, collecting.id())
                .expectBody()
                .json(
                        """
                        {"offers": [{"offer_id": "%s", "order_id": "%s"}]}
                        """
                                .formatted(dispatch.lastOffer(second), second),
                        JsonCompareMode.STRICT);
        assertThat(dispatch.pairedWith(second)).contains(first);
        assertThat(dispatch.load(collecting)).isEqualTo(2);
        // Now one order waits for one free rider, so the surge is over.
        assertThat(dispatch.offeredTo(free)).containsExactly(third);
        assertThat(dispatch.pairedWith(third)).isEmpty();
    }

    /** The radius around the restaurant counts, not the whole city. */
    @Test
    void aFreeRiderWhoIsTooFarAwayDoesNotEndTheSurge() {
        User collecting = dispatch.riderAt(1000);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        dispatch.riderAt(20_000);

        UUID second = dispatch.readyOrder(3);
        dispatch.runDueSteps();

        assertThat(dispatch.pairedWith(second)).contains(first);
    }

    /** NONE shows that the situation would make a pair without the hindrance. */
    @ParameterizedTest
    @EnumSource
    void whoDoesNotFitIsNotAsked(Hindrance hindrance) {
        User collecting = dispatch.riderAt(1000);
        dispatch.setCapacity(collecting, hindrance == Hindrance.TWO_ORDERS ? 3 : 2);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        switch (hindrance) {
            case NONE, OPPOSITE_DIRECTION -> {}
            case PICKED_UP -> dispatch.change(collecting, first, "PICKED_UP", 200);
            case OTHER_RESTAURANT -> moveToAnotherRestaurant(first, TestUsers.POSITION);
            case NO_FREE_PLACE -> dispatch.setCapacity(collecting, 1);
            case OFFLINE ->
                    jdbc.sql(
                                    "UPDATE rider_locations SET received_at = now() - interval '61 s' WHERE rider_id = :id")
                            .param("id", collecting.id())
                            .update();
            case TWO_ORDERS -> dispatch.acceptedOrder(collecting, north(2));
        }
        User free = dispatch.riderAt(100);

        UUID order = dispatch.readyOrder(hindrance == Hindrance.OPPOSITE_DIRECTION ? -2 : 3);
        dispatch.readyOrder(3);
        assertThat(dispatcher.runNextStep()).isTrue();

        User expected = hindrance == Hindrance.NONE ? collecting : free;
        assertThat(dispatch.offeredTo(expected)).containsExactly(order);
        assertThat(dispatch.pairedWith(order).isPresent()).isEqualTo(hindrance == Hindrance.NONE);
    }

    /** A rider who has only been asked may let the first order pass. */
    @Test
    void whoHasNotAcceptedTheFirstOrderIsNotCollecting() {
        User asked = dispatch.riderAt(1000);
        dispatch.readyOrder(2);
        dispatch.runDueSteps();
        User free = dispatch.riderAt(100);

        UUID order = dispatch.readyOrder(3);
        dispatch.readyOrder(3);
        assertThat(dispatcher.runNextStep()).isTrue();

        assertThat(dispatch.load(asked)).isEqualTo(1);
        assertThat(dispatch.offeredTo(free)).containsExactly(order);
    }

    /**
     * The first customer of the nearer rider lives to the side, so the second waits 3.8 minutes.
     */
    @Test
    void ofTwoWhoFitTheOneWithTheShorterDelayIsAsked() {
        User sameRoad = dispatch.riderAt(1000);
        dispatch.acceptedOrder(sameRoad, north(2));
        User nearer = dispatch.riderAt(100);
        dispatch.acceptedOrder(nearer, new GeoPoint(12.95, 77.6137));

        UUID order = dispatch.readyOrder(3);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(sameRoad)).containsExactly(order);

        UUID next = dispatch.readyOrder(3);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(nearer)).as("the only one left").containsExactly(next);
        assertThat(dispatch.pairedWith(next)).isPresent();
    }

    @ParameterizedTest(name = "limit {0} s above the delay: pair {1}")
    @CsvSource({"0, true", "-1, false"})
    void theLimitItselfStillFits(int secondsAbove, boolean pair) {
        User collecting = dispatch.riderAt(1000);
        dispatch.acceptedOrder(collecting, north(2));
        Duration delay = arrivals.delayOfSecond(TestUsers.POSITION, north(2), north(3));
        assertThat(delay).isEqualTo(Duration.ofMinutes(2));

        UUID order = dispatch.readyOrder(3);
        dispatcherWith(new Pairing(true, delay.plusSeconds(secondsAbove), 1)).runNextStep();

        assertThat(dispatch.offeredTo(collecting)).containsExactly(order);
        assertThat(dispatch.pairedWith(order).isPresent()).isEqualTo(pair);
    }

    @Test
    void switchedOffTheNearestRiderIsAskedAlsoInASurge() {
        User collecting = dispatch.riderAt(1000);
        dispatch.acceptedOrder(collecting, north(2));
        User free = dispatch.riderAt(100);

        UUID order = dispatch.readyOrder(3);
        dispatch.readyOrder(3);
        dispatcherWith(new Pairing(false, Duration.ofMinutes(6), 1)).runNextStep();

        assertThat(dispatch.offeredTo(free)).containsExactly(order);
        assertThat(dispatch.pairedWith(order)).isEmpty();
    }

    @Test
    void anUnansweredSecondOfferFreesOnePlaceAndAsksSomebodyElse() {
        User collecting = dispatch.riderAt(1000);
        UUID first = dispatch.acceptedOrder(collecting, north(2));
        UUID second = dispatch.readyOrder(3);
        dispatch.runDueSteps();
        assertThat(dispatch.pairedWith(second)).contains(first);

        // Two more orders keep the surge, so that only having been asked speaks against this rider.
        User free = dispatch.riderAt(3000);
        dispatch.letPass(second, OFFER_SECONDS);
        UUID third = dispatch.readyOrder(-3);
        UUID fourth = dispatch.readyOrder(-3);
        for (UUID later : new UUID[] {third, fourth}) {
            jdbc.sql(
                            "UPDATE dispatch_jobs SET due_at = now() + interval '1 min' WHERE order_id = :id")
                    .param("id", later)
                    .update();
        }
        dispatch.runDueSteps();

        assertThat(dispatch.load(collecting)).isEqualTo(1);
        assertThat(dispatch.offeredTo(collecting)).isEmpty();
        assertThat(dispatch.offeredTo(free)).containsExactly(second);
        dispatch.orders
                .get(collecting, first)
                .expectBody()
                .jsonPath("$.rider_id")
                .isEqualTo(collecting.id().toString());
    }

    /** Counted by hand: around one restaurant 3 orders and 1 rider, around the other 1 and 1. */
    @Test
    void anAdminSeesWhereOrdersWait() {
        jdbc.sql("UPDATE offers SET paired_with = NULL").update();
        User collecting = dispatch.riderAt(1000);
        dispatch.acceptedOrder(collecting, north(2));
        UUID second = dispatch.readyOrder(3);
        dispatch.runDueSteps();
        expectOfferedPairAndNobodyWaiting();
        dispatch.accept(collecting, collecting.id(), dispatch.lastOffer(second))
                .expectStatus()
                .isOk();

        dispatch.riderAt(200);
        dispatch.riderAt(20_000);
        for (int i = 0; i < 3; i++) {
            dispatch.readyOrder(3);
        }
        UUID farRestaurant = moveToAnotherRestaurant(dispatch.readyOrder(3), north(20));

        client.get()
                .uri("/api/dispatch/surge")
                .header("Authorization", "Bearer " + dispatch.orders.admin.token())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json(
                        """
                        {"pairing_enabled": true, "waiting_orders": 4, "free_riders": 2,
                         "restaurants": [
                           {"restaurant_id": "%s", "waiting_orders": 3, "free_riders": 1, "surge": true},
                           {"restaurant_id": "%s", "waiting_orders": 1, "free_riders": 1, "surge": false}],
                         "pairs_last_hour": {"offered": 1, "accepted": 1}}
                        """
                                .formatted(dispatch.orders.restaurant.id(), farRestaurant),
                        JsonCompareMode.STRICT);
    }

    /** An order that somebody is being asked for does not wait. */
    private void expectOfferedPairAndNobodyWaiting() {
        client.get()
                .uri("/api/dispatch/surge")
                .header("Authorization", "Bearer " + dispatch.orders.admin.token())
                .exchange()
                .expectBody()
                .jsonPath("$.waiting_orders")
                .isEqualTo(0)
                .jsonPath("$.pairs_last_hour.offered")
                .isEqualTo(1)
                .jsonPath("$.pairs_last_hour.accepted")
                .isEqualTo(0);
    }

    private UUID moveToAnotherRestaurant(UUID order, GeoPoint position) {
        UUID restaurant = users.createComplete(Role.RESTAURANT).id();
        jdbc.sql("UPDATE restaurants SET lat = :lat, lng = :lng WHERE id = :id")
                .param("lat", position.lat())
                .param("lng", position.lng())
                .param("id", restaurant)
                .update();
        jdbc.sql("UPDATE orders SET restaurant_id = :restaurant WHERE id = :id")
                .param("restaurant", restaurant)
                .param("id", order)
                .update();
        return restaurant;
    }

    /** The same worker with another setting, without starting a second application. */
    private Dispatcher dispatcherWith(Pairing pairing) {
        DispatchProperties changed =
                new DispatchProperties(
                        properties.workers(),
                        properties.pollEvery(),
                        properties.offerValidFor(),
                        properties.askAgainAfter(),
                        properties.radiusKm(),
                        properties.wideRadiusKm(),
                        properties.widenAfter(),
                        properties.retry(),
                        properties.pauseAfterError(),
                        pairing);
        PairFinder pairs = new PairFinder(orders, surge, places, arrivals, changed);
        return new Dispatcher(jobs, offers, orders, places, pairs, changed, transaction);
    }
}
