package com.indiaai.tomato.riders;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.common.OpenTransaction;
import com.indiaai.tomato.riders.LocationStore.NearbyRider;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The places of the riders. A place is taken when an order is offered and given back when the offer
 * or the order ends, see ADR-0005. A transaction may touch only one rider, see DOM-0003.
 */
@Component
public class RiderPlaces {

    private final LocationStore locations;
    private final JdbcClient jdbc;

    RiderPlaces(LocationStore locations, JdbcClient jdbc) {
        this.locations = locations;
        this.jdbc = jdbc;
    }

    /** Takes a place of the nearest rider who is online, has one free, and is not excluded. */
    public Optional<UUID> reserveNearest(
            GeoPoint restaurant, double radiusMetres, Collection<UUID> excluded) {
        OpenTransaction.require();
        Optional<UUID> rider =
                locations
                        .lockNearestFree(restaurant, radiusMetres, excluded)
                        .map(NearbyRider::riderId);
        rider.ifPresent(id -> changeLoad(id, 1));
        return rider;
    }

    public void release(UUID riderId) {
        OpenTransaction.require();
        changeLoad(riderId, -1);
    }

    /** Calculated by the database, so that two changes at once cannot lose one of them. */
    private void changeLoad(UUID riderId, int change) {
        jdbc.sql("UPDATE riders SET load = load + :change WHERE id = :id")
                .param("change", change)
                .param("id", riderId)
                .update();
    }
}
