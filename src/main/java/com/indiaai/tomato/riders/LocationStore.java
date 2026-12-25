package com.indiaai.tomato.riders;

import com.indiaai.tomato.common.GeoPoint;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The latest position of each rider. An interface, because the technology behind it may change, see
 * ADR-0011. Positions only suggest a rider; they never decide an assignment.
 */
public interface LocationStore {

    record NearbyRider(UUID riderId, double metres) {}

    record LastPosition(GeoPoint point, Instant receivedAt, boolean online) {}

    /** False when the phone recorded this position before the stored one; nothing changes then. */
    boolean store(UUID riderId, GeoPoint position, OffsetDateTime recordedAtOrNull);

    /** The first ping of riders who have just been created, in the transaction of the caller. */
    void storeFirst(Map<UUID, GeoPoint> positions);

    /** Riders without a stored position are missing in the answer. */
    Map<UUID, LastPosition> findLast(Collection<UUID> riderIds);

    /**
     * The nearest rider who is online, has a free place and is at most {@code radiusMetres} away in
     * a straight line. The rider stays locked until the transaction ends, so the place is still
     * free when the caller takes it. Riders whom another transaction has locked are passed over.
     */
    Optional<NearbyRider> lockNearestFree(
            GeoPoint centre, double radiusMetres, Collection<UUID> excluded);

    /**
     * The first of these riders who is online, has exactly one order or open offer, and a free
     * place. Locks and passes over like {@link #lockNearestFree}.
     */
    Optional<UUID> lockFirstWithOneOrder(List<UUID> bestFirst);

    /** Positions of the riders who are online and have no order and no open offer. */
    List<GeoPoint> findWithoutOrders();
}
