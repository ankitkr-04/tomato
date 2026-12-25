package com.indiaai.tomato.tracking;

import com.indiaai.tomato.orders.OrderTracking;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrders;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Reads all watched orders at once and hands each stream its order. */
@Component
class Tracker {

    private static final Logger log = LoggerFactory.getLogger(Tracker.class);

    private final OpenStreams streams;
    private final OrderTracking orders;
    private final LocationStore locations;
    private boolean failing;

    Tracker(OpenStreams streams, OrderTracking orders, LocationStore locations) {
        this.streams = streams;
        this.orders = orders;
        this.locations = locations;
    }

    /** Called by one thread at a time. */
    void refresh() {
        // Taken before reading: whatever changes after a stream was opened is then in the answer.
        List<TrackingStream> open = streams.all();
        if (open.isEmpty()) {
            return;
        }
        Map<UUID, TrackedOrder> orderById =
                readOrNothing(
                        open.stream().map(TrackingStream::orderId).collect(Collectors.toSet()));
        Instant now = Instant.now();
        open.forEach(stream -> stream.update(orderById.get(stream.orderId()), now));
    }

    /** Streams outlive a database that restarts. They still get their keepalives. */
    private Map<UUID, TrackedOrder> readOrNothing(Set<UUID> orderIds) {
        try {
            Map<UUID, TrackedOrder> read = read(orderIds);
            if (failing) {
                log.info("Tracking works again");
                failing = false;
            }
            return read;
        } catch (RuntimeException exception) {
            if (!failing) {
                log.warn("Tracking cannot read the orders, streams stay open", exception);
                failing = true;
            }
            return Map.of();
        }
    }

    private Map<UUID, TrackedOrder> read(Set<UUID> orderIds) {
        List<Progress> progress = orders.read(orderIds);
        Set<UUID> riderIds =
                progress.stream()
                        .map(Progress::riderIdOrNull)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
        Map<UUID, LastPosition> positions =
                riderIds.isEmpty() ? Map.of() : locations.findLast(riderIds);
        CarriedOrders carried = orders.readCarried(riderIds);
        Map<UUID, TrackedOrder> orderById = new HashMap<>();
        for (Progress order : progress) {
            LastPosition rider =
                    order.riderIdOrNull() == null ? null : positions.get(order.riderIdOrNull());
            orderById.put(order.id(), new TrackedOrder(order, rider, carried.besides(order)));
        }
        return orderById;
    }
}
