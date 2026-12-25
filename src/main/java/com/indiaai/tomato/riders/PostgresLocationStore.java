package com.indiaai.tomato.riders;

import com.indiaai.tomato.common.GeoPoint;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@EnableConfigurationProperties(RiderProperties.class)
class PostgresLocationStore implements LocationStore {

    private final JdbcClient jdbc;
    private final double onlineSeconds;

    PostgresLocationStore(JdbcClient jdbc, RiderProperties properties) {
        this.jdbc = jdbc;
        this.onlineSeconds = properties.onlineFor().toMillis() / 1000.0;
    }

    /**
     * The phone's times are compared only while the stored position is fresh. Otherwise a phone
     * whose clock was once ahead would be ignored until the real time has caught up.
     */
    @Override
    public boolean store(UUID riderId, GeoPoint position, OffsetDateTime recordedAtOrNull) {
        return jdbc.sql(
                                // IS NOT TRUE, because a comparison with a missing time gives
                                // NULL, and a plain NOT would then drop the ping.
                                """
                                INSERT INTO rider_locations AS stored (rider_id, lat, lng, recorded_at, received_at)
                                VALUES (:riderId, :lat, :lng, :recordedAt, clock_timestamp())
                                ON CONFLICT (rider_id) DO UPDATE
                                SET lat = excluded.lat, lng = excluded.lng, recorded_at = excluded.recorded_at,
                                    received_at = clock_timestamp()
                                WHERE (excluded.recorded_at < stored.recorded_at
                                    AND stored.received_at >= clock_timestamp() - make_interval(secs => :onlineSeconds)
                                ) IS NOT TRUE
                                """)
                        .param("riderId", riderId)
                        .param("lat", position.lat())
                        .param("lng", position.lng())
                        .param("recordedAt", recordedAtOrNull)
                        .param("onlineSeconds", onlineSeconds)
                        .update()
                == 1;
    }

    @Override
    public void storeFirst(Map<UUID, GeoPoint> positions) {
        jdbc.sql(
                        """
                        INSERT INTO rider_locations (rider_id, lat, lng, received_at)
                        SELECT rider_id, lat, lng, clock_timestamp()
                        FROM unnest(CAST(:riderIds AS uuid[]), CAST(:lats AS float8[]), CAST(:lngs AS float8[]))
                            AS position (rider_id, lat, lng)
                        """)
                .param("riderIds", toArray(positions.keySet()))
                .param("lats", positions.values().stream().mapToDouble(GeoPoint::lat).toArray())
                .param("lngs", positions.values().stream().mapToDouble(GeoPoint::lng).toArray())
                .update();
    }

    @Override
    public Map<UUID, LastPosition> findLast(Collection<UUID> riderIds) {
        Map<UUID, LastPosition> found = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT rider_id, lat, lng, received_at,
                               received_at >= statement_timestamp() - make_interval(secs => :onlineSeconds) AS online
                        FROM rider_locations
                        WHERE rider_id = ANY (CAST(:riderIds AS uuid[]))
                        """)
                .param("onlineSeconds", onlineSeconds)
                .param("riderIds", toArray(riderIds))
                .query(row -> {
                    found.put(
                            row.getObject("rider_id", UUID.class),
                            new LastPosition(
                                    new GeoPoint(row.getDouble("lat"), row.getDouble("lng")),
                                    row.getObject("received_at", OffsetDateTime.class).toInstant(),
                                    row.getBoolean("online")));
                });
        return found;
    }

    /**
     * The square is cheap and skips most riders who are too far away. The exact distance then cuts
     * its corners off, so the result is a circle. See ADR-0014.
     *
     * <p>SKIP LOCKED, because waiting for one rider and then taking another would leave both
     * locked, and two workers could block each other for ever. See DOM-0003.
     */
    @Override
    public Optional<NearbyRider> lockNearestFree(
            GeoPoint centre, double radiusMetres, Collection<UUID> excluded) {
        return jdbc.sql(
                        // 6371000 is the radius of the earth in metres. The limit of the cosine
                        // avoids a division by zero at a pole.
                        """
                        SELECT rider_id, metres
                        FROM (
                            SELECT rider_id,
                                   2 * 6371000 * asin(sqrt(
                                       power(sind((lat - :lat) / 2), 2)
                                       + cosd(:lat) * cosd(lat) * power(sind((lng - :lng) / 2), 2))) AS metres
                            FROM rider_locations
                            WHERE abs(lat - :lat) <= degrees(:radius / 6371000.0)
                              AND abs(lng - :lng) <= degrees(:radius / 6371000.0) / greatest(cosd(:lat), 0.01)
                              AND received_at >= statement_timestamp() - make_interval(secs => :onlineSeconds)
                        ) AS in_square
                        JOIN riders ON riders.id = rider_id
                        WHERE metres <= :radius
                          AND load < capacity
                          AND rider_id <> ALL (CAST(:excluded AS uuid[]))
                        ORDER BY metres, rider_id
                        LIMIT 1
                        FOR NO KEY UPDATE OF riders SKIP LOCKED
                        """)
                .param("lat", centre.lat())
                .param("lng", centre.lng())
                .param("radius", radiusMetres)
                .param("onlineSeconds", onlineSeconds)
                .param("excluded", toArray(excluded))
                .query(NearbyRider.class)
                .optional();
    }

    @Override
    public Optional<UUID> lockFirstWithOneOrder(List<UUID> bestFirst) {
        return jdbc.sql(
                        """
                        SELECT riders.id
                        FROM unnest(CAST(:riderIds AS uuid[])) WITH ORDINALITY AS wanted (id, place)
                        JOIN riders ON riders.id = wanted.id
                        JOIN rider_locations ON rider_id = riders.id
                        WHERE load = 1 AND load < capacity
                          AND received_at >= statement_timestamp() - make_interval(secs => :onlineSeconds)
                        ORDER BY place
                        LIMIT 1
                        FOR NO KEY UPDATE OF riders SKIP LOCKED
                        """)
                .param("riderIds", toArray(bestFirst))
                .param("onlineSeconds", onlineSeconds)
                .query(UUID.class)
                .optional();
    }

    @Override
    public List<GeoPoint> findWithoutOrders() {
        return jdbc.sql(
                        """
                        SELECT lat, lng FROM rider_locations JOIN riders ON riders.id = rider_id
                        WHERE load = 0
                          AND received_at >= statement_timestamp() - make_interval(secs => :onlineSeconds)
                        """)
                .param("onlineSeconds", onlineSeconds)
                .query(GeoPoint.class)
                .list();
    }

    private static String[] toArray(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).toArray(String[]::new);
    }
}
