package com.indiaai.tomato.riders;

import com.indiaai.tomato.common.GeoPoint;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The latest position of each rider. An interface, because the technology behind it may change, see
 * ADR-0011. Positions only suggest a rider; they never decide an assignment.
 */
public interface LocationStore {

    record NearbyRider(UUID riderId, double metres) {}

    /** False when the phone recorded this position before the stored one; nothing changes then. */
    boolean store(UUID riderId, GeoPoint position, OffsetDateTime recordedAtOrNull);

    /** The first ping of riders who have just been created, in the transaction of the caller. */
    void storeFirst(Map<UUID, GeoPoint> positions);

    /** Online riders at most {@code radiusMetres} away in a straight line, nearest first. */
    List<NearbyRider> findNearestOnline(GeoPoint centre, double radiusMetres, int limit);
}
