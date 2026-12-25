package com.indiaai.tomato.tracking;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import com.indiaai.tomato.tracking.TrackingState.Eta;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Estimates when the food arrives. This rule may change, see ADR-0011; the table is in SPEC-0005.
 */
final class ArrivalRule {

    private static final double SECONDS_PER_HOUR = 3600;

    private ArrivalRule() {}

    /**
     * The status is passed separately, because an event may tell about one that the order has left
     * already.
     */
    static Optional<Eta> estimate(
            OrderStatus status,
            Progress order,
            LastPosition riderOrNull,
            TrackingProperties settings) {
        double delivery = ride(order.restaurant(), order.customer(), settings);
        return switch (status) {
            case ACCEPTED -> {
                double kitchen = kitchenSecondsLeft(order, settings);
                yield eta(order, Math.max(0, kitchen) + delivery, kitchen < 0);
            }
            case READY ->
                    riderOrNull == null
                            ? eta(order, delivery, true)
                            : eta(
                                    order,
                                    ride(riderOrNull.point(), order.restaurant(), settings)
                                            + delivery,
                                    !riderOrNull.online());
            case PICKED_UP ->
                    riderOrNull == null
                            ? eta(order, delivery, true)
                            : eta(
                                    order,
                                    ride(riderOrNull.point(), order.customer(), settings),
                                    !riderOrNull.online());
            case PLACED, DELIVERED, CANCELLED, DELIVERY_FAILED -> Optional.empty();
        };
    }

    /** From the restaurant to the customer. */
    static Duration ride(Progress order, TrackingProperties settings) {
        return Duration.ofSeconds(Math.round(ride(order.restaurant(), order.customer(), settings)));
    }

    /** Negative when the kitchen needs longer than assumed. */
    private static double kitchenSecondsLeft(Progress order, TrackingProperties settings) {
        return Duration.between(
                                order.readAt(),
                                order.acceptedAtOrNull().plus(settings.preparation()))
                        .toMillis()
                / 1000.0;
    }

    private static double ride(GeoPoint from, GeoPoint to, TrackingProperties settings) {
        return from.kilometresTo(to)
                * settings.roadFactor()
                / settings.speedKmh()
                * SECONDS_PER_HOUR;
    }

    private static Optional<Eta> eta(Progress order, double seconds, boolean uncertain) {
        long rounded = Math.round(seconds);
        return Optional.of(
                new Eta(
                        rounded,
                        order.readAt().plusSeconds(rounded).truncatedTo(ChronoUnit.SECONDS),
                        uncertain));
    }
}
