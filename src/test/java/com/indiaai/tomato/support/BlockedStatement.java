package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Proves that a race really happens: the test goes on only after PostgreSQL reports the wait. */
public final class BlockedStatement {

    private BlockedStatement() {}

    public static void await(JdbcClient jdbc, String startOfStatement) throws InterruptedException {
        await(jdbc, startOfStatement, 1);
    }

    /** For several requests that wait with the same statement. */
    public static void await(JdbcClient jdbc, String startOfStatement, int count)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (jdbc.sql(
                                """
                                SELECT count(*) FROM pg_stat_activity
                                WHERE wait_event_type = 'Lock' AND starts_with(query, :start)
                                """)
                        .param("start", startOfStatement)
                        .query(Integer.class)
                        .single()
                < count) {
            assertThat(Instant.now()).as("the request never waited").isBefore(deadline);
            Thread.sleep(10);
        }
    }
}
