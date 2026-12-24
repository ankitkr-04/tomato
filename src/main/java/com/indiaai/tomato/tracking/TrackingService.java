package com.indiaai.tomato.tracking;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.orders.OrderTracking;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
@EnableConfigurationProperties(TrackingProperties.class)
class TrackingService {

    private static final Logger log = LoggerFactory.getLogger(TrackingService.class);

    /** Random, so that after a restart not all clients come back in the same moment. */
    private static final int MIN_RECONNECT_MILLIS = 1000;

    private static final int MAX_RECONNECT_MILLIS = 3000;

    /** The stream ends itself, see {@link TrackingStream}. The default would cut it after 30 s. */
    private static final long NO_TIMEOUT = 0;

    private final OrderTracking orders;
    private final OpenStreams streams;
    private final TrackingProperties settings;

    TrackingService(OrderTracking orders, OpenStreams streams, TrackingProperties settings) {
        this.orders = orders;
        this.streams = streams;
        this.settings = settings;
    }

    /** The first event comes with the next refresh. */
    SseEmitter open(Caller caller, UUID orderId) {
        orders.requireVisible(caller, orderId);
        Instant now = Instant.now();
        Instant latestEnd = now.plus(settings.maxDuration());
        Instant endsAt =
                caller.tokenExpiresAt().isBefore(latestEnd) ? caller.tokenExpiresAt() : latestEnd;
        SseEmitter emitter = new SseEmitter(NO_TIMEOUT);
        TrackingStream stream =
                new TrackingStream(caller.id(), orderId, now, endsAt, emitter, settings);
        stream.onEnd(() -> streams.remove(stream));
        sendReconnectTime(emitter);
        streams.add(stream);
        log.debug("Stream opened for order {}", orderId);
        return emitter;
    }

    /** Sent at once, so the client gets the headers and knows that it is connected. */
    private static void sendReconnectTime(SseEmitter emitter) {
        int millis =
                ThreadLocalRandom.current().nextInt(MIN_RECONNECT_MILLIS, MAX_RECONNECT_MILLIS + 1);
        try {
            emitter.send(SseEmitter.event().reconnectTime(millis));
        } catch (IOException exception) {
            // Before the response has started, the emitter only keeps it.
            throw new UncheckedIOException(exception);
        }
    }
}
