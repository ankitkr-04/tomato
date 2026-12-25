package com.indiaai.tomato.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderAssignments.WaitingRestaurant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("fast")
class SurgeTests {

    private static final GeoPoint CENTRE = new GeoPoint(12.95, 77.61);
    // 0.1 degrees are 11 km.
    private static final GeoPoint SUBURB = new GeoPoint(13.05, 77.61);

    @ParameterizedTest(name = "{0} waiting, {1} free, above {2}: {3}")
    @CsvSource({
        "1, 0, 1, true",
        "3, 3, 1, false",
        "4, 3, 1, true",
        "6, 3, 2, false",
        "7, 3, 2, true",
        // 0 means always.
        "1, 9, 0, true"
    })
    void isWhenMoreOrdersWaitThanRidersAreFree(
            int waiting, int free, double above, boolean expected) {
        Surge surge = new Surge(List.of(waiting(CENTRE, waiting)), freeAt(CENTRE, free));

        assertThat(surge.isAbove(above)).isEqualTo(expected);
    }

    /** Together 5 orders wait for 5 riders, but the riders are where the orders are not. */
    @Test
    void isCountedAroundTheRestaurant() {
        List<GeoPoint> riders = new ArrayList<>(freeAt(CENTRE, 1));
        riders.addAll(freeAt(SUBURB, 4));
        Surge city = new Surge(List.of(waiting(CENTRE, 4), waiting(SUBURB, 1)), riders);

        assertThat(city.isAbove(1)).isFalse();
        assertThat(city.around(CENTRE, 5).isAbove(1)).isTrue();
        assertThat(city.around(CENTRE, 5).waitingOrders()).isEqualTo(4);
        assertThat(city.around(SUBURB, 5).isAbove(1)).isFalse();
        assertThat(city.around(CENTRE, 12)).isEqualTo(city);
    }

    private static WaitingRestaurant waiting(GeoPoint position, int orders) {
        return new WaitingRestaurant(UUID.randomUUID(), position, orders);
    }

    private static List<GeoPoint> freeAt(GeoPoint position, int riders) {
        return Collections.nCopies(riders, position);
    }
}
