package com.indiaai.tomato.dispatch;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** One job for each order that still needs a rider. See ADR-0004. */
@Repository
class JobRepository {

    /** The times are measured by the database, so the clock of this machine does not matter. */
    record Job(UUID orderId, double secondsReady, double secondsOverdue, int tries) {}

    private final JdbcClient jdbc;

    JobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID orderId) {
        jdbc.sql(
                        """
                        INSERT INTO dispatch_jobs (order_id, ready_since, due_at)
                        VALUES (:orderId, clock_timestamp(), clock_timestamp())
                        """)
                .param("orderId", orderId)
                .update();
    }

    /** Locks the job that has been due longest. Jobs that other workers hold are passed over. */
    Optional<Job> claim() {
        return jdbc.sql(
                        """
                        SELECT order_id,
                               extract(epoch FROM clock_timestamp() - ready_since) AS seconds_ready,
                               extract(epoch FROM clock_timestamp() - due_at) AS seconds_overdue,
                               tries
                        FROM dispatch_jobs
                        WHERE due_at <= statement_timestamp()
                        ORDER BY due_at
                        LIMIT 1
                        FOR UPDATE SKIP LOCKED
                        """)
                .query(Job.class)
                .optional();
    }

    /** Also orders that have ended in the meantime; their job goes when it is next due. */
    List<UUID> findWithoutOffer() {
        return jdbc.sql(
                        """
                        SELECT order_id FROM dispatch_jobs
                        WHERE NOT EXISTS (
                            SELECT FROM offers
                            WHERE offers.order_id = dispatch_jobs.order_id AND status IN ('PENDING', 'ACCEPTED'))
                        """)
                .query(UUID.class)
                .list();
    }

    /** After an offer, or while one runs. The next search counts its tries from the start. */
    void sleepUntil(UUID orderId, OffsetDateTime end) {
        jdbc.sql("UPDATE dispatch_jobs SET due_at = :end, tries = 0 WHERE order_id = :orderId")
                .param("end", end)
                .param("orderId", orderId)
                .update();
    }

    void retryIn(UUID orderId, Duration delay) {
        jdbc.sql(
                        """
                        UPDATE dispatch_jobs
                        SET due_at = clock_timestamp() + make_interval(secs => :seconds), tries = tries + 1
                        WHERE order_id = :orderId
                        """)
                .param("seconds", delay.toMillis() / 1000.0)
                .param("orderId", orderId)
                .update();
    }

    /** Never earlier than planned: another worker may have made an offer in the meantime. */
    void pause(UUID orderId, Duration delay) {
        jdbc.sql(
                        """
                        UPDATE dispatch_jobs
                        SET due_at = greatest(due_at, clock_timestamp() + make_interval(secs => :seconds))
                        WHERE order_id = :orderId
                        """)
                .param("seconds", delay.toMillis() / 1000.0)
                .param("orderId", orderId)
                .update();
    }

    void delete(UUID orderId) {
        jdbc.sql("DELETE FROM dispatch_jobs WHERE order_id = :orderId")
                .param("orderId", orderId)
                .update();
    }
}
