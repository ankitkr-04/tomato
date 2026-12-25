package com.indiaai.tomato.tracking;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrder;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Offers the rules of tracking to support and dispatch, so that all count with the same times. */
@Component
public class Arrivals {

    public record Arrival(Instant at, long seconds, boolean uncertain) {}

    private final TrackingProperties settings;

    Arrivals(TrackingProperties settings) {
        this.settings = settings;
    }

    /** Empty before the payment and after the end. {@code others}: the rider's other orders. */
    public Optional<Arrival> expected(
            Progress order, LastPosition riderOrNull, List<CarriedOrder> others) {
        return ArrivalRule.estimate(order.status(), order, riderOrNull, others, settings)
                .map(eta -> new Arrival(eta.arrivesAt(), eta.seconds(), eta.uncertain()));
    }

    /** From the restaurant to the customer. */
    public Duration ride(Progress order) {
        return ArrivalRule.ride(order, settings);
    }

    /** How much later the farther of two customers gets the food when one rider brings both. */
    public Duration delayOfSecond(GeoPoint restaurant, GeoPoint one, GeoPoint other) {
        return Duration.ofSeconds(
                Math.round(RouteRule.delayOfSecond(restaurant, one, other, settings)));
    }

    public Duration preparation() {
        return settings.preparation();
    }
}
