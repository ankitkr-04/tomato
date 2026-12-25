package com.indiaai.tomato.testing;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.riders.LocationStore.NearbyRider;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The search returns one rider, so a complete list asks again without those already found. */
public final class NearbyRiders {

    private NearbyRiders() {}

    public static List<NearbyRider> findAll(
            LocationStore locations, GeoPoint centre, double radiusMetres) {
        List<NearbyRider> found = new ArrayList<>();
        Optional<NearbyRider> next;
        do {
            next =
                    locations.lockNearestFree(
                            centre,
                            radiusMetres,
                            found.stream().map(NearbyRider::riderId).toList());
            next.ifPresent(found::add);
        } while (next.isPresent());
        return found;
    }
}
