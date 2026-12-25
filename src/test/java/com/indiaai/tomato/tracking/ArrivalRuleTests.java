package com.indiaai.tomato.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import com.indiaai.tomato.tracking.TrackingState.Eta;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * All points lie on one meridian, where 0.01 degrees are 1.11195 km. Times 1.4 at 20 km/h, that is
 * a ride of 280.2 seconds. The restaurant is at 12.95 and the customer at 12.97, so 560.4 seconds.
 */
@Tag("fast")
class ArrivalRuleTests {

    private static final Instant NOW = Instant.parse("2026-12-25T13:00:00.700Z");
    private static final double LNG = 77.61;

    @ParameterizedTest(name = "{0}, accepted {1} minutes ago, rider at {2}, online {3}: {4} s")
    @CsvSource({
        // 10 minutes of cooking left, then the ride.
        "ACCEPTED, 5, , , 1160, false",
        "ACCEPTED, 15, , , 560, false",
        // The kitchen is late.
        "ACCEPTED, 16, , , 560, true",
        // No rider has accepted, or no position of the rider is stored.
        "READY, 20, , , 560, true",
        "PICKED_UP, 20, , , 560, true",
        // To the restaurant, then to the customer.
        "READY, 20, 12.94, true, 841, false",
        "READY, 20, 12.95, true, 560, false",
        "READY, 20, 12.94, false, 841, true",
        // Only to the customer.
        "PICKED_UP, 20, 12.95, true, 560, false",
        "PICKED_UP, 20, 12.96, true, 280, false",
        "PICKED_UP, 20, 12.97, true, 0, false",
        "PICKED_UP, 20, 12.96, false, 280, true"
    })
    void estimatesFromTheStatusAndTheDistances(
            OrderStatus status,
            int acceptedMinutesAgo,
            Double riderLatOrNull,
            Boolean online,
            long seconds,
            boolean uncertain) {
        LastPosition rider =
                riderLatOrNull == null
                        ? null
                        : new LastPosition(new GeoPoint(riderLatOrNull, LNG), NOW, online);

        assertThat(
                        ArrivalRule.estimate(
                                status,
                                order(acceptedMinutesAgo),
                                rider,
                                List.of(),
                                TestSettings.DEFAULTS))
                .contains(
                        new Eta(
                                seconds,
                                Instant.parse("2026-12-25T13:00:00Z").plusSeconds(seconds),
                                uncertain));
    }

    @ParameterizedTest
    @EnumSource(names = {"PLACED", "DELIVERED", "CANCELLED", "DELIVERY_FAILED"})
    void estimatesNothingBeforeThePaymentAndAfterTheEnd(OrderStatus status) {
        assertThat(ArrivalRule.estimate(status, order(20), null, List.of(), TestSettings.DEFAULTS))
                .isEmpty();
    }

    /**
     * Known distance: a quarter of the way around the earth, and between two places in the city.
     */
    @Test
    void measuresTheStraightDistance() {
        assertThat(new GeoPoint(0.0, 0.0).kilometresTo(new GeoPoint(0.0, 90.0)))
                .isCloseTo(10007.5, within(0.1));
        assertThat(new GeoPoint(0.0, 179.0).kilometresTo(new GeoPoint(0.0, -179.0)))
                .isCloseTo(222.4, within(0.1));
        assertThat(new GeoPoint(60.0, 10.0).kilometresTo(new GeoPoint(60.0, 11.0)))
                .isCloseTo(55.6, within(0.1));
    }

    private static Progress order(int acceptedMinutesAgo) {
        return new Progress(
                UUID.randomUUID(),
                OrderStatus.READY,
                null,
                new GeoPoint(12.95, LNG),
                new GeoPoint(12.97, LNG),
                NOW.minusSeconds(60L * acceptedMinutesAgo),
                List.of(),
                NOW);
    }
}
