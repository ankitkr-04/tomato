package com.indiaai.tomato.tracking;

import static com.indiaai.tomato.orders.OrderStatus.ACCEPTED;
import static com.indiaai.tomato.orders.OrderStatus.DELIVERED;
import static com.indiaai.tomato.orders.OrderStatus.PICKED_UP;
import static com.indiaai.tomato.orders.OrderStatus.PLACED;
import static com.indiaai.tomato.orders.OrderStatus.READY;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.orders.OrderTracking.StatusEvent;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** One stream with a recorder instead of a connection. The test says what time it is. */
@Tag("fast")
class TrackingStreamTests {

    private static final Instant START = Instant.parse("2026-12-25T13:00:00Z");
    private static final Duration QUIET = Duration.ofMillis(100);

    /** Keeps "status READY", "location READY", "keepalive" and "closed" in order. */
    private static final class Recorder extends SseEmitter {

        final BlockingQueue<String> sent = new LinkedBlockingQueue<>();
        volatile CountDownLatch blockade = new CountDownLatch(0);
        volatile IOException failure;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (failure != null) {
                throw failure;
            }
            String name = "keepalive";
            for (DataWithMediaType part : builder.build()) {
                if (part.getData() instanceof String text && text.startsWith("event:")) {
                    name = text.lines().findFirst().orElseThrow().substring("event:".length());
                } else if (part.getData() instanceof TrackingState state) {
                    name += " " + state.status();
                }
            }
            sent.add(name);
            try {
                blockade.await();
            } catch (InterruptedException exception) {
                throw new IOException(exception);
            }
        }

        @Override
        public void complete() {
            sent.add("closed");
        }
    }

    private final Recorder client = new Recorder();
    private final TrackingStream stream = stream(START.plus(Duration.ofHours(2)));

    private Instant now = START;

    @Test
    void theFirstEventIsThePresentStateWithoutTheHistory() throws Exception {
        refresh(order(PLACED, ACCEPTED, READY), null);

        assertThat(nextSent()).isEqualTo("status READY");
        expectSilence();
    }

    @Test
    void statusesBetweenTwoRefreshesAreAllSent() throws Exception {
        refresh(order(PLACED), null);
        assertThat(nextSent()).isEqualTo("status PLACED");

        refresh(order(PLACED, ACCEPTED, READY), null);

        assertThat(nextSent()).isEqualTo("status ACCEPTED");
        assertThat(nextSent()).isEqualTo("status READY");
        expectSilence();
    }

    @Test
    void theStreamEndsAfterTheLastStatus() throws Exception {
        refresh(order(PLACED, ACCEPTED, READY, PICKED_UP), rider(12.96, 0, true));
        assertThat(nextSent()).isEqualTo("status PICKED_UP");

        refresh(order(PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED), rider(12.96, 0, true));

        assertThat(nextSent()).isEqualTo("status DELIVERED");
        assertThat(nextSent()).isEqualTo("closed");
        refresh(order(PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED), null);
        expectSilence();
    }

    @Test
    void aNewPingIsSentAlsoFromTheSamePlace() throws Exception {
        List<OrderStatus> path = List.of(PLACED, ACCEPTED, READY, PICKED_UP);
        refresh(order(path), rider(12.96, 0, true));
        assertThat(nextSent()).isEqualTo("status PICKED_UP");

        now = START.plusSeconds(4);
        refresh(order(path), rider(12.96, 0, true));
        expectSilence();

        now = START.plusSeconds(5);
        refresh(order(path), rider(12.96, 5, true));
        assertThat(nextSent()).isEqualTo("location PICKED_UP");
        expectSilence();
    }

    @Test
    void anAcceptedOfferIsSentAlthoughTheStatusStays() throws Exception {
        refresh(order(PLACED, ACCEPTED, READY), null);
        assertThat(nextSent()).isEqualTo("status READY");

        refresh(order(PLACED, ACCEPTED, READY), rider(12.94, 0, true));

        assertThat(nextSent()).isEqualTo("location READY");
    }

    @Test
    void anOldPositionIsAnnouncedOnce() throws Exception {
        refresh(order(PLACED, ACCEPTED, READY, PICKED_UP), rider(12.96, 0, true));
        assertThat(nextSent()).isEqualTo("status PICKED_UP");

        refresh(order(PLACED, ACCEPTED, READY, PICKED_UP), rider(12.96, 0, false));
        assertThat(nextSent()).isEqualTo("location PICKED_UP");

        refresh(order(PLACED, ACCEPTED, READY, PICKED_UP), rider(12.96, 0, false));
        expectSilence();
    }

    /** Without a rider the ride stays equally long, so the arrival moves with the clock. */
    @Test
    void anArrivalTimeThatMovesIsSentEvery30Seconds() throws Exception {
        refresh(order(PLACED, ACCEPTED, READY), null);
        assertThat(nextSent()).isEqualTo("status READY");

        now = START.plusSeconds(14);
        refresh(order(PLACED, ACCEPTED, READY), null);
        expectSilence();

        now = START.plusSeconds(29);
        refresh(order(PLACED, ACCEPTED, READY), null);
        assertThat(nextSent()).isEqualTo("keepalive");
        expectSilence();

        now = START.plusSeconds(30);
        refresh(order(PLACED, ACCEPTED, READY), null);
        assertThat(nextSent()).isEqualTo("location READY");
    }

    @Test
    void aSilentStreamGetsAKeepaliveAlsoWithoutADatabase() throws Exception {
        now = START.plusSeconds(14);
        stream.update(null, now);
        expectSilence();

        now = START.plusSeconds(15);
        stream.update(null, now);
        assertThat(nextSent()).isEqualTo("keepalive");

        now = START.plusSeconds(29);
        stream.update(null, now);
        expectSilence();
    }

    @Test
    void theStreamIsClosedWhenItsTimeIsOver() throws Exception {
        TrackingStream shortStream = stream(START.plusSeconds(10));

        shortStream.update(null, START.plusSeconds(9));
        expectSilence();
        shortStream.update(null, START.plusSeconds(10));

        assertThat(nextSent()).isEqualTo("closed");
    }

    /** The first write hangs. Everything else must return at once and lose no status. */
    @Test
    void aBlockedClientGetsAllStatusesAfterwards() throws Exception {
        client.blockade = new CountDownLatch(1);
        refresh(order(PLACED), null);
        assertThat(nextSent()).isEqualTo("status PLACED");

        refresh(order(PLACED, ACCEPTED), null);
        refresh(order(PLACED, ACCEPTED, READY), null);
        expectSilence();
        client.blockade.countDown();
        // The next refresh after the client reads again.
        waitUntilIdle();
        refresh(order(PLACED, ACCEPTED, READY), null);

        assertThat(nextSent()).isEqualTo("status ACCEPTED");
        assertThat(nextSent()).isEqualTo("status READY");
    }

    @Test
    void closingDuringABlockedWriteHappensRightAfterIt() throws Exception {
        client.blockade = new CountDownLatch(1);
        refresh(order(PLACED), null);
        assertThat(nextSent()).isEqualTo("status PLACED");

        stream.close(now);
        expectSilence();
        client.blockade.countDown();

        assertThat(nextSent()).isEqualTo("closed");
        expectSilence();
    }

    /** The keepalive is the last thing a turn does, so closing is noticed only after it. */
    @Test
    void closingDuringABlockedKeepaliveIsNotForgotten() throws Exception {
        client.blockade = new CountDownLatch(1);
        now = START.plusSeconds(15);
        stream.update(null, now);
        assertThat(nextSent()).isEqualTo("keepalive");

        stream.close(now);
        client.blockade.countDown();

        assertThat(nextSent()).isEqualTo("closed");
    }

    @Test
    void aClientThatIsGoneEndsItsStream() throws Exception {
        CountDownLatch ended = new CountDownLatch(1);
        stream.onEnd(ended::countDown);
        client.failure = new IOException("Broken pipe");

        refresh(order(PLACED), null);

        assertThat(ended.await(5, TimeUnit.SECONDS)).isTrue();
        client.failure = null;
        refresh(order(PLACED), null);
        expectSilence();
    }

    private TrackingStream stream(Instant endsAt) {
        return new TrackingStream(
                UUID.randomUUID(), ORDER, START, endsAt, client, TestSettings.DEFAULTS);
    }

    private static final UUID ORDER = UUID.randomUUID();

    private void refresh(Progress order, LastPosition riderOrNull) {
        stream.update(new TrackedOrder(order, riderOrNull, List.of()), now);
    }

    private String nextSent() throws InterruptedException {
        String next = client.sent.poll(5, TimeUnit.SECONDS);
        waitUntilIdleUnlessBlocked();
        return next;
    }

    private void expectSilence() throws InterruptedException {
        assertThat(client.sent.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
    }

    private void waitUntilIdleUnlessBlocked() throws InterruptedException {
        if (client.blockade.getCount() == 0) {
            waitUntilIdle();
        }
    }

    /** The sending thread needs a moment after its last write. */
    private void waitUntilIdle() throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(5);
        while (stream.isSending()) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(1);
        }
    }

    private static LastPosition rider(double lat, int receivedAtSecond, boolean online) {
        return new LastPosition(
                new GeoPoint(lat, 77.61), START.plusSeconds(receivedAtSecond), online);
    }

    private Progress order(OrderStatus... path) {
        return order(List.of(path));
    }

    private Progress order(List<OrderStatus> path) {
        List<StatusEvent> events = new ArrayList<>();
        for (OrderStatus status : path) {
            events.add(new StatusEvent(100 + events.size(), status, Instant.EPOCH));
        }
        return new Progress(
                ORDER,
                path.getLast(),
                UUID.randomUUID(),
                new GeoPoint(12.95, 77.61),
                new GeoPoint(12.97, 77.61),
                START,
                events,
                now);
    }
}
