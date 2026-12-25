package com.indiaai.tomato.tracking;

import static com.indiaai.tomato.orders.OrderStatus.ACCEPTED;
import static com.indiaai.tomato.orders.OrderStatus.PICKED_UP;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers.User;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** An application of its own with small limits, so that a test can reach them. */
@ApiTest
@Import({TestTracking.class, TrackingLimitsTests.SmallBuffers.class})
@TestPropertySource(
        properties = {
            "tomato.tracking.max-streams=5",
            "tomato.tracking.max-streams-per-user=2",
            "server.tomcat.connection-timeout=1s"
        })
class TrackingLimitsTests {

    /** With the normal buffers of the operating system, thousands of events fit in. */
    static class SmallBuffers {

        @Bean
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> smallSendBuffer() {
            return factory ->
                    factory.addConnectorCustomizers(
                            connector -> connector.setProperty("socket.txBufSize", "4096"));
        }
    }

    @Autowired private TestTracking tracking;
    @Autowired private Tracker tracker;
    @Autowired private OpenStreams streams;
    @Autowired private TrackingThread thread;

    private final List<TestStream> open = new ArrayList<>();

    @AfterEach
    void endAllStreams() {
        streams.closeAll();
        streams.acceptNew();
    }

    @Test
    void oneUserAndTheWholeServerHaveALimit() throws Exception {
        UUID order = tracking.order(ACCEPTED);
        User customer = tracking.orders.customer;
        User restaurant = tracking.orders.restaurant;
        User admin = tracking.orders.admin;

        assertThat(statusOfNew(customer, order)).isEqualTo(200);
        assertThat(statusOfNew(customer, order)).isEqualTo(200);
        assertThat(statusOfNew(customer, order)).isEqualTo(429);
        assertThat(bodyOfLast()).contains("TOO_MANY_STREAMS");
        assertThat(statusOfNew(restaurant, order)).isEqualTo(200);
        assertThat(statusOfNew(restaurant, order)).isEqualTo(200);
        assertThat(statusOfNew(admin, order)).isEqualTo(200);
        assertThat(statusOfNew(admin, order)).isEqualTo(503);
        assertThat(bodyOfLast()).contains("BUSY");
        assertThat(open.getLast().response().headers().firstValue("Retry-After")).contains("1");

        TrackingStream first = streams.all().getFirst();
        first.close(Instant.now());
        awaitStreams(4);
        assertThat(statusOfNew(admin, order)).isEqualTo(200);
    }

    /** The slow client never reads. Its small buffers are full after a few events. */
    @Test
    void aClientThatDoesNotReadDelaysNobodyAndIsCutOff() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        tracking.ping(tracking.rider, 12.94);
        try (Socket slow = openWithoutReading(tracking.orders.restaurant, order);
                TestStream normal = tracking.watch(tracking.orders.customer, order)) {
            awaitStreams(2);
            tracker.refresh();
            normal.expectStatus("PICKED_UP");

            Duration slowest = Duration.ZERO;
            Instant deadline = Instant.now().plusSeconds(20);
            while (streams.all().size() == 2) {
                assertThat(Instant.now()).as("never cut off").isBefore(deadline);
                awaitIdle(tracking.orders.customer);
                Instant start = Instant.now();
                tracking.ping(tracking.rider, 12.94);
                tracker.refresh();
                normal.next("location");
                Duration taken = Duration.between(start, Instant.now());
                slowest = taken.compareTo(slowest) > 0 ? taken : slowest;
            }

            // The write of the slow client was blocked for a whole second.
            assertThat(slowest).isLessThan(Duration.ofMillis(900));
            assertThat(streams.all().getFirst().userId()).isEqualTo(tracking.orders.customer.id());
            assertThat(slow.isConnected()).isTrue();
        }
    }

    @Test
    void stoppingEndsTheStreamsAndRefusesNewOnes() throws Exception {
        UUID order = tracking.order(ACCEPTED);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            stream.expectStatus("ACCEPTED");

            thread.stop();
            stream.expectEnd();
            assertThat(statusOfNew(tracking.orders.customer, order)).isEqualTo(503);
            assertThat(streams.all()).isEmpty();
        } finally {
            thread.start();
        }
        assertThat(statusOfNew(tracking.orders.customer, order)).isEqualTo(200);
    }

    /**
     * The client may have an event a moment before the server is ready for the next one. A refresh
     * in between is kept for the next refresh, and here nobody else starts one.
     */
    private void awaitIdle(User user) throws InterruptedException {
        while (streams.all().stream()
                .anyMatch(stream -> stream.userId().equals(user.id()) && stream.isSending())) {
            Thread.sleep(1);
        }
    }

    private int statusOfNew(User caller, UUID order) throws IOException, InterruptedException {
        open.add(tracking.watch(caller, order));
        return open.getLast().status();
    }

    private String bodyOfLast() throws IOException {
        return new String(open.getLast().response().body().readAllBytes(), StandardCharsets.UTF_8);
    }

    private Socket openWithoutReading(User caller, UUID order) throws IOException {
        Socket socket = new Socket();
        // Must be set before connecting to have an effect.
        socket.setReceiveBufferSize(1024);
        socket.connect(new InetSocketAddress("localhost", tracking.port()));
        socket.getOutputStream()
                .write(
                        """
                        GET /api/orders/%s/track HTTP/1.1
                        Host: localhost
                        Authorization: Bearer %s

                        """
                                .formatted(order, caller.token())
                                .replace("\n", "\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
        return socket;
    }

    private void awaitStreams(int count) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(5);
        while (streams.all().size() != count) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(5);
        }
    }
}
