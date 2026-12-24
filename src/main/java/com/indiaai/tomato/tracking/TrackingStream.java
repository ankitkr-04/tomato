package com.indiaai.tomato.tracking;

import com.indiaai.tomato.orders.OrderTracking.StatusEvent;
import com.indiaai.tomato.tracking.TrackingState.Eta;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * One client that watches one order. Sending waits for the client, so it happens on a virtual
 * thread, at most one at a time for each stream. Only that thread touches the emitter: closing it
 * from another one would wait for a blocked write.
 */
class TrackingStream {

    private static final Logger log = LoggerFactory.getLogger(TrackingStream.class);

    private final UUID userId;
    private final UUID orderId;
    private final Instant endsAt;
    private final SseEmitter emitter;
    private final TrackingProperties settings;

    /** One place, so a slow client cannot pile up memory. The newest entry has all events. */
    private final AtomicReference<TrackedOrder> newest = new AtomicReference<>();

    private final AtomicBoolean sending = new AtomicBoolean();
    private volatile boolean closing;
    private volatile boolean ended;

    // Used only by the thread that has set "sending".
    private TrackingState lastState;
    private long lastEvent;
    private Instant lastWrite;

    private Runnable onEnd = () -> {};

    TrackingStream(
            UUID userId,
            UUID orderId,
            Instant openedAt,
            Instant endsAt,
            SseEmitter emitter,
            TrackingProperties settings) {
        this.userId = userId;
        this.orderId = orderId;
        this.lastWrite = openedAt;
        this.endsAt = endsAt;
        this.emitter = emitter;
        this.settings = settings;
    }

    UUID userId() {
        return userId;
    }

    UUID orderId() {
        return orderId;
    }

    /** Called when the stream is over for any reason, maybe more than once. */
    void onEnd(Runnable action) {
        onEnd = action;
        emitter.onCompletion(this::end);
        emitter.onError(_ -> end());
    }

    /** Never waits. Without an order, only a keepalive or the end may be due. */
    void update(TrackedOrder orderOrNull, Instant now) {
        if (orderOrNull != null) {
            newest.set(orderOrNull);
        }
        wake(now);
    }

    boolean isSending() {
        return sending.get();
    }

    /** Never waits. A blocked write ends first. */
    void close(Instant now) {
        closing = true;
        wake(now);
    }

    private void wake(Instant now) {
        if (!ended && sending.compareAndSet(false, true)) {
            Thread.startVirtualThread(() -> work(now));
        }
    }

    private void work(Instant now) {
        try {
            sendWhatIsDue(now);
        } catch (IOException exception) {
            // Spring and Tomcat clean up the request themselves.
            log.debug("Client of order {} is gone: {}", orderId, exception.getMessage());
            end();
        } catch (RuntimeException exception) {
            if (!ended) {
                log.error("Cannot send to a client of order {}", orderId, exception);
                end();
                emitter.complete();
            }
        } finally {
            sending.set(false);
        }
        // Closing may have been asked for after the check above.
        if (closing) {
            wake(now);
        }
    }

    private void sendWhatIsDue(Instant now) throws IOException {
        TrackedOrder order = newest.getAndSet(null);
        if (order != null) {
            sendNews(order, now);
        }
        boolean finished = lastState != null && lastState.status().isFinal();
        if (finished || closing || !now.isBefore(endsAt)) {
            end();
            emitter.complete();
        } else if (!now.isBefore(lastWrite.plus(settings.keepaliveEvery()))) {
            emitter.send(SseEmitter.event().comment(" keepalive"));
            lastWrite = now;
        }
    }

    private void sendNews(TrackedOrder tracked, Instant now) throws IOException {
        List<StatusEvent> events = tracked.order().events();
        if (lastState == null) {
            send("status", tracked.stateAt(tracked.order().status(), settings), now);
        } else {
            long sentBefore = lastEvent;
            for (StatusEvent event : events) {
                if (event.number() > sentBefore) {
                    send("status", tracked.stateAt(event.status(), settings), now);
                }
            }
            TrackingState state = tracked.stateAt(tracked.order().status(), settings);
            if (events.getLast().number() == sentBefore && isWorthSending(state)) {
                send("location", state, now);
            }
        }
        lastEvent = events.getLast().number();
    }

    /** The arrival time of a waiting order moves a little every second, which nobody needs. */
    private boolean isWorthSending(TrackingState state) {
        if (state.riderLocation() != null
                && !state.riderLocation().equals(lastState.riderLocation())) {
            return true;
        }
        Eta eta = state.eta();
        Eta sent = lastState.eta();
        return eta != null
                && sent != null
                && (eta.uncertain() != sent.uncertain()
                        || Duration.between(sent.arrivesAt(), eta.arrivesAt())
                                        .abs()
                                        .compareTo(settings.resendArrivalAfter())
                                >= 0);
    }

    private void send(String event, TrackingState state, Instant now) throws IOException {
        emitter.send(SseEmitter.event().name(event).data(state, MediaType.APPLICATION_JSON));
        lastState = state;
        lastWrite = now;
    }

    private void end() {
        ended = true;
        onEnd.run();
    }
}
