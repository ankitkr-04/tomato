package com.indiaai.tomato.tracking;

import static com.indiaai.tomato.orders.OrderStatus.ACCEPTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.TomatoApplication;
import com.indiaai.tomato.support.ApiTest;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;

/** A second application on the same database, with the real refresh, as on the server. */
@ApiTest
@Import(TestTracking.class)
class TrackingThreadTests {

    /** The web server would wait 30 seconds for an open stream. */
    private static final Duration SOON = Duration.ofSeconds(5);

    @Autowired private TestTracking tracking;
    @Autowired private HikariDataSource database;

    @Test
    void eventsComeByThemselvesAndOpenStreamsDoNotDelayTheStop() throws Exception {
        UUID order = tracking.order(ACCEPTED);
        ConfigurableApplicationContext server = startServer();
        try (TestStream stream =
                new TestStream(
                        server.getEnvironment()
                                .getRequiredProperty("local.server.port", Integer.class),
                        tracking.orders.customer,
                        order)) {
            stream.expectStatus("ACCEPTED");
            tracking.change(tracking.orders.restaurant, order, "READY");
            stream.expectStatus("READY");

            Instant start = Instant.now();
            server.close();

            stream.expectEnd();
            assertThat(Duration.between(start, Instant.now())).isLessThan(SOON);
        } finally {
            server.close();
        }
    }

    private ConfigurableApplicationContext startServer() {
        return new SpringApplicationBuilder(TomatoApplication.class)
                // As arguments: application.yaml would win over default properties.
                .run(
                        "--server.port=0",
                        "--spring.datasource.url=" + database.getJdbcUrl(),
                        "--spring.datasource.username=" + database.getUsername(),
                        "--spring.datasource.password=" + database.getPassword(),
                        "--tomato.auth.jwt-secret=" + ApiTest.SECRET,
                        "--tomato.payments.webhook-secret=" + ApiTest.WEBHOOK_SECRET,
                        "--tomato.tracking.refresh-every=100ms",
                        "--tomato.dispatch.workers=0");
    }
}
