package com.indiaai.tomato.tracking;

import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrder;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import com.indiaai.tomato.tracking.TrackingState.Eta;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Estimates when the food arrives. This rule may change, see ADR-0011; the table is in SPEC-0005.
 */
final class ArrivalRule {

    private ArrivalRule() {}

    /**
     * The status is passed separately, because an event may tell about one that the order has left
     * already. {@code others} are the rider's other orders, which may come first.
     */
    static Optional<Eta> estimate(
            OrderStatus status,
            Progress order,
            LastPosition riderOrNull,
            List<CarriedOrder> others,
            TrackingProperties settings) {
        double delivery = RouteRule.ride(order.restaurant(), order.customer(), settings);
        return switch (status) {
            case ACCEPTED -> {
                double kitchen = kitchenSecondsLeft(order, settings);
                yield eta(order, Math.max(0, kitchen) + delivery, kitchen < 0);
            }
            case READY, PICKED_UP ->
                    riderOrNull == null
                            ? eta(order, delivery, true)
                            : eta(
                                    order,
                                    RouteRule.secondsUntil(
                                            order.id(),
                                            riderOrNull.point(),
                                            with(order, status, others),
                                            settings),
                                    !riderOrNull.online());
            case PLACED, DELIVERED, CANCELLED, DELIVERY_FAILED -> Optional.empty();
        };
    }

    /** From the restaurant to the customer. */
    static Duration ride(Progress order, TrackingProperties settings) {
        return Duration.ofSeconds(
                Math.round(RouteRule.ride(order.restaurant(), order.customer(), settings)));
    }

    private static List<CarriedOrder> with(
            Progress order, OrderStatus status, List<CarriedOrder> others) {
        List<CarriedOrder> all = new ArrayList<>(others);
        all.add(new CarriedOrder(order.id(), status, order.restaurant(), order.customer()));
        return all;
    }

    /** Negative when the kitchen needs longer than assumed. */
    private static double kitchenSecondsLeft(Progress order, TrackingProperties settings) {
        return Duration.between(
                                order.readAt(),
                                order.acceptedAtOrNull().plus(settings.preparation()))
                        .toMillis()
                / 1000.0;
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
