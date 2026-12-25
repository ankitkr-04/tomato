package com.indiaai.tomato.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrder;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * One kilometre is a ride of 252 seconds (times 1.4 at 20 km/h), a stop is 120 seconds. The points
 * are given in kilometres north and east of the restaurant.
 */
@Tag("fast")
class RouteRuleTests {

    private static final GeoPoint RESTAURANT = at(0, 0);
    private static final GeoPoint OTHER_RESTAURANT = at(-1, 0);

    /** The table of SPEC-0010. */
    @ParameterizedTest(name = "{0}: {5} minutes")
    @CsvSource({
        "same road, 2, 0, 3, 0, 2.0",
        "next door, 3, 0, 3, 0, 2.0",
        "60 degrees apart, 2, 0, 1, 1.7321, 10.4",
        "opposite sides, 1, 0, -1, 0, 10.4",
        "opposite sides and far, 3, 0, -3, 0, 27.2"
    })
    void theDelayOfTheSecondCustomer(
            String name, double north, double east, double north2, double east2, double minutes) {
        GeoPoint one = at(north, east);
        GeoPoint other = at(north2, east2);

        assertThat(delay(one, other) / 60).as(name).isCloseTo(minutes, within(0.05));
        assertThat(delay(other, one)).as("exchanged").isEqualTo(delay(one, other));
    }

    @Test
    void whatIsOnTheBikeGoesToTheNearestCustomerFirst() {
        CarriedOrder far = order(1, OrderStatus.PICKED_UP, RESTAURANT, at(3, 0));
        CarriedOrder near = order(2, OrderStatus.PICKED_UP, RESTAURANT, at(1, 0));

        assertThat(seconds(near, at(0, 0), far, near)).isEqualTo(252);
        // One kilometre, a stop, two kilometres.
        assertThat(seconds(far, at(0, 0), far, near)).isEqualTo(252 + 120 + 504);
    }

    @Test
    void whatIsOnTheBikeComesBeforeWhatHasToBeCollected() {
        CarriedOrder waiting = order(1, OrderStatus.READY, RESTAURANT, at(1, 0));
        CarriedOrder onTheBike = order(2, OrderStatus.PICKED_UP, RESTAURANT, at(2, 0));

        assertThat(seconds(onTheBike, at(1, 0), waiting, onTheBike)).isEqualTo(252);
        // One kilometre, a stop, two back to the restaurant, one to the customer.
        assertThat(seconds(waiting, at(1, 0), waiting, onTheBike)).isEqualTo(252 + 120 + 504 + 252);
    }

    @Test
    void twoOrdersOfOneRestaurantAreCollectedTogether() {
        CarriedOrder far = order(1, OrderStatus.READY, RESTAURANT, at(3, 0));
        CarriedOrder near = order(2, OrderStatus.READY, RESTAURANT, at(1, 0));

        assertThat(seconds(near, at(-1, 0), far, near)).isEqualTo(252 + 252);
        assertThat(seconds(far, at(-1, 0), far, near)).isEqualTo(252 + 252 + 120 + 504);
    }

    @Test
    void ofTwoRestaurantsTheOneOfTheOlderOrderIsFirst() {
        CarriedOrder older = order(1, OrderStatus.READY, RESTAURANT, at(1, 0));
        CarriedOrder newer = order(2, OrderStatus.READY, OTHER_RESTAURANT, at(0.5, 0));

        // The other restaurant is nearer to the rider, its customer is on the way. Still second.
        assertThat(seconds(older, at(-1, 0), newer, older)).isEqualTo(252 + 252);
        assertThat(seconds(newer, at(-1, 0), newer, older)).isEqualTo(252 + 252 + 120 + 504 + 378);
    }

    @Test
    void threeOrdersOneOnTheBikeAndTwoToCollect() {
        CarriedOrder onTheBike = order(3, OrderStatus.PICKED_UP, RESTAURANT, at(-1, 0));
        CarriedOrder far = order(1, OrderStatus.READY, RESTAURANT, at(2, 0));
        CarriedOrder near = order(2, OrderStatus.READY, RESTAURANT, at(1, 0));

        // 1 km, a stop, 1 km back, 1 km, a stop, 1 km.
        assertThat(seconds(far, at(-2, 0), far, near, onTheBike)).isEqualTo(4 * 252 + 2 * 120);
    }

    private static double delay(GeoPoint one, GeoPoint other) {
        return RouteRule.delayOfSecond(RESTAURANT, one, other, TestSettings.DEFAULTS);
    }

    private static long seconds(CarriedOrder asked, GeoPoint rider, CarriedOrder... all) {
        return Math.round(
                RouteRule.secondsUntil(asked.id(), rider, List.of(all), TestSettings.DEFAULTS));
    }

    private static CarriedOrder order(
            int age, OrderStatus status, GeoPoint restaurant, GeoPoint customer) {
        return new CarriedOrder(new UUID(0, age), status, restaurant, customer);
    }

    private static GeoPoint at(double kmNorth, double kmEast) {
        double kmPerDegree = 111.195;
        return new GeoPoint(
                12.95 + kmNorth / kmPerDegree,
                77.61 + kmEast / kmPerDegree / Math.cos(Math.toRadians(12.95)));
    }
}
