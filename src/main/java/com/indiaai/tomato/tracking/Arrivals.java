package com.indiaai.tomato.tracking;

import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Offers the arrival rule of tracking to support, so that both name the same time. */
@Component
public class Arrivals {

    public record Arrival(Instant at, long seconds, boolean uncertain) {}

    private final TrackingProperties settings;

    Arrivals(TrackingProperties settings) {
        this.settings = settings;
    }

    /** Empty before the payment and after the end. */
    public Optional<Arrival> expected(Progress order, LastPosition riderOrNull) {
        return ArrivalRule.estimate(order.status(), order, riderOrNull, settings)
                .map(eta -> new Arrival(eta.arrivesAt(), eta.seconds(), eta.uncertain()));
    }

    /** From the restaurant to the customer. */
    public Duration ride(Progress order) {
        return ArrivalRule.ride(order, settings);
    }

    public Duration preparation() {
        return settings.preparation();
    }
}
