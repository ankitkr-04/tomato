package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.dispatch.RiderSearches.RiderSearch;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OfferRepository {

    /** Exactly the two fields of the brief. */
    record OpenOffer(UUID offerId, UUID orderId) {}

    record LiveOffer(UUID id, UUID riderId, OfferStatus status, OffsetDateTime expiresAt) {}

    /** {@code secondsAgo} counts from the end of the last offer to this rider. */
    record AskedRider(UUID riderId, double secondsAgo) {}

    /** Offers of a second order on the same route. */
    record PairCount(int offered, int accepted) {}

    private final JdbcClient jdbc;

    OfferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<OpenOffer> findOpen(UUID riderId) {
        return jdbc.sql(
                        """
                        SELECT id AS offer_id, order_id FROM offers
                        WHERE rider_id = :riderId AND status = 'PENDING' AND expires_at > statement_timestamp()
                        ORDER BY id
                        """)
                .param("riderId", riderId)
                .query(OpenOffer.class)
                .list();
    }

    /** Without a lock, because the order has to be locked before the offer. See DOM-0003. */
    Optional<UUID> findOrder(UUID offerId, UUID riderId) {
        return jdbc.sql("SELECT order_id FROM offers WHERE id = :id AND rider_id = :riderId")
                .param("id", offerId)
                .param("riderId", riderId)
                .query(UUID.class)
                .optional();
    }

    List<AskedRider> findAsked(UUID orderId) {
        return jdbc.sql(
                        """
                        SELECT rider_id, extract(epoch FROM clock_timestamp() - max(ended_at)) AS seconds_ago
                        FROM offers WHERE order_id = :orderId AND status = 'EXPIRED'
                        GROUP BY rider_id
                        """)
                .param("orderId", orderId)
                .query(AskedRider.class)
                .list();
    }

    /** A cancelled order keeps the time at which its rider had accepted. */
    Map<UUID, Instant> findAcceptedAt(Collection<UUID> orderIds) {
        Map<UUID, Instant> found = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT order_id, max(accepted_at) AS accepted_at FROM offers
                        WHERE order_id = ANY (CAST(:orderIds AS uuid[])) AND accepted_at IS NOT NULL
                        GROUP BY order_id
                        """)
                .param("orderIds", orderIds.stream().map(UUID::toString).toArray(String[]::new))
                .query(row -> {
                    found.put(
                            row.getObject("order_id", UUID.class),
                            row.getObject("accepted_at", OffsetDateTime.class).toInstant());
                });
        return found;
    }

    RiderSearch countAsked(UUID orderId) {
        return jdbc.sql(
                        """
                        SELECT count(DISTINCT rider_id) AS asked,
                               count(DISTINCT rider_id) FILTER (WHERE status = 'EXPIRED') AS passed
                        FROM offers WHERE order_id = :orderId
                        """)
                .param("orderId", orderId)
                .query(RiderSearch.class)
                .single();
    }

    PairCount countPairsOfLastHour() {
        return jdbc.sql(
                        """
                        SELECT count(*) AS offered, count(*) FILTER (WHERE accepted_at IS NOT NULL) AS accepted
                        FROM offers
                        WHERE paired_with IS NOT NULL AND created_at > statement_timestamp() - interval '1 hour'
                        """)
                .query(PairCount.class)
                .single();
    }

    /** Returns when the offer ends. */
    OffsetDateTime insert(UUID orderId, UUID riderId, UUID pairedWithOrNull, Duration validFor) {
        return jdbc.sql(
                        // One reading of the clock, so that the offer has exactly its length.
                        """
                        INSERT INTO offers (order_id, rider_id, paired_with, created_at, expires_at)
                        SELECT :orderId, :riderId, CAST(:pairedWith AS uuid), time, time + make_interval(secs => :seconds)
                        FROM clock_timestamp() AS time
                        RETURNING expires_at
                        """)
                .param("orderId", orderId)
                .param("riderId", riderId)
                .param("pairedWith", pairedWithOrNull)
                .param("seconds", validFor.toMillis() / 1000.0)
                .query(OffsetDateTime.class)
                .single();
    }

    OfferStatus lock(UUID offerId) {
        return jdbc.sql("SELECT status FROM offers WHERE id = :id FOR NO KEY UPDATE")
                .param("id", offerId)
                .query(OfferStatus.class)
                .single();
    }

    Optional<LiveOffer> lockLive(UUID orderId) {
        return jdbc.sql(
                        """
                        SELECT id, rider_id, status, expires_at FROM offers
                        WHERE order_id = :orderId AND status IN ('PENDING', 'ACCEPTED')
                        FOR NO KEY UPDATE
                        """)
                .param("orderId", orderId)
                .query(LiveOffer.class)
                .optional();
    }

    /**
     * False when the offer is over or was answered. Call it only with the offer locked: if this
     * statement had to wait itself, PostgreSQL might not look at the clock again. See DOM-0002.
     */
    boolean accept(UUID offerId) {
        return jdbc.sql(
                                """
                                UPDATE offers SET status = 'ACCEPTED', accepted_at = clock_timestamp()
                                WHERE id = :id AND status = 'PENDING' AND expires_at > clock_timestamp()
                                """)
                        .param("id", offerId)
                        .update()
                == 1;
    }

    /** False while the rider still has time. */
    boolean expire(UUID offerId) {
        return jdbc.sql(
                                """
                                UPDATE offers SET status = 'EXPIRED', ended_at = expires_at
                                WHERE id = :id AND status = 'PENDING' AND expires_at <= clock_timestamp()
                                """)
                        .param("id", offerId)
                        .update()
                == 1;
    }

    void cancel(UUID offerId) {
        jdbc.sql(
                        """
                        UPDATE offers SET status = 'CANCELLED', ended_at = clock_timestamp()
                        WHERE id = :id AND status IN ('PENDING', 'ACCEPTED')
                        """)
                .param("id", offerId)
                .update();
    }
}
