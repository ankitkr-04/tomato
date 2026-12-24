package com.indiaai.tomato.riders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.riders.LocationStore.NearbyRider;
import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.NearbyRiders;
import com.indiaai.tomato.support.TestUsers;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The search has no endpoint of its own, so these tests ask the store. */
@ApiTest
class NearestRiderTests {

    private static final GeoPoint RESTAURANT = new GeoPoint(12.9716, 77.5946);
    private static final double RADIUS = 5000;

    @Autowired private LocationStore locations;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;

    /** Other tests leave riders in the same city. */
    @BeforeEach
    void removeOtherPositions() {
        jdbc.sql("DELETE FROM rider_locations").update();
    }

    /** The expected distances come from another formula, calculated outside this project. */
    @Test
    void findsTheNearestFirstWithTheirDistance() {
        UUID far = riderAt(13.005, 77.57);
        UUID near = riderAt(12.975, 77.605);
        UUID middle = riderAt(12.95, 77.61);

        List<NearbyRider> found = NearbyRiders.findAll(locations, RESTAURANT, RADIUS);

        assertThat(found).extracting(NearbyRider::riderId).containsExactly(near, middle, far);
        assertThat(found.get(0).metres()).isCloseTo(1188.6, within(0.1));
        assertThat(found.get(1).metres()).isCloseTo(2924.6, within(0.1));
        assertThat(found.get(2).metres()).isCloseTo(4571.4, within(0.1));
    }

    @Test
    void passesOverFullAndExcludedRiders() {
        UUID excluded = riderAt(12.972, 77.595);
        UUID full = riderAt(12.973, 77.596);
        UUID oneLeft = riderAt(12.975, 77.605);
        riderAt(12.95, 77.61);
        jdbc.sql("UPDATE riders SET load = 2 WHERE id = :id").param("id", full).update();
        jdbc.sql("UPDATE riders SET load = 1 WHERE id = :id").param("id", oneLeft).update();

        assertThat(locations.lockNearestFree(RESTAURANT, RADIUS, List.of(excluded)))
                .map(NearbyRider::riderId)
                .contains(oneLeft);
    }

    /** 4.45 km to the north and 4.38 km to the east, together 6.24 km. */
    @Test
    void aCornerOfTheSquareIsOutsideTheCircle() {
        UUID corner = riderAt(13.0116, 77.635);

        assertThat(NearbyRiders.findAll(locations, RESTAURANT, RADIUS)).isEmpty();
        assertThat(NearbyRiders.findAll(locations, RESTAURANT, 6241))
                .extracting(NearbyRider::riderId)
                .containsExactly(corner);
    }

    /** Straight north and straight east, where the square touches the circle. */
    @Test
    void theSquareCutsNothingOffTheCircle() {
        UUID north = riderAt(12.9716 + 0.04496, 77.5946);
        UUID east = riderAt(12.9716, 77.5946 + 0.04613);

        assertThat(NearbyRiders.findAll(locations, RESTAURANT, RADIUS))
                .hasSize(2)
                .allMatch(rider -> rider.metres() > 4990)
                .extracting(NearbyRider::riderId)
                .containsExactlyInAnyOrder(north, east);
    }

    @Test
    void aRiderIsOnlineForSixtySeconds() {
        UUID online = riderAt(12.975, 77.605);
        UUID offline = riderAt(12.975, 77.605);
        users.createComplete(Role.RIDER);
        lastPingWas(online, 59);
        lastPingWas(offline, 61);

        assertThat(NearbyRiders.findAll(locations, RESTAURANT, RADIUS))
                .extracting(NearbyRider::riderId)
                .containsExactly(online);
    }

    /** The square has no sensible width there, but the search must not fail. */
    @Test
    void survivesAPlaceAtThePole() {
        assertThat(NearbyRiders.findAll(locations, new GeoPoint(90.0, 0.0), RADIUS)).isEmpty();
    }

    private UUID riderAt(double lat, double lng) {
        UUID id = users.createComplete(Role.RIDER).id();
        assertThat(locations.store(id, new GeoPoint(lat, lng), null)).isTrue();
        return id;
    }

    private void lastPingWas(UUID rider, int secondsAgo) {
        jdbc.sql(
                        """
                        UPDATE rider_locations
                        SET received_at = clock_timestamp() - make_interval(secs => :seconds)
                        WHERE rider_id = :id
                        """)
                .param("seconds", secondsAgo)
                .param("id", rider)
                .update();
    }
}
