package com.indiaai.tomato.tracking;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * How long a rider needs with several orders. Straight lines and fixed assumptions, see SPEC-0005
 * and SPEC-0010. This rule may change, see ADR-0011.
 */
final class RouteRule {

    private static final double SECONDS_PER_HOUR = 3600;

    private RouteRule() {}

    static double ride(GeoPoint from, GeoPoint to, TrackingProperties settings) {
        return from.kilometresTo(to)
                * settings.roadFactor()
                / settings.speedKmh()
                * SECONDS_PER_HOUR;
    }

    /**
     * How much later than by a direct ride the farther customer gets the food. The nearer one is
     * always first: both sequences contain the way between the two, so only the first leg differs.
     */
    static double delayOfSecond(
            GeoPoint restaurant, GeoPoint one, GeoPoint other, TrackingProperties settings) {
        double toOne = ride(restaurant, one, settings);
        double toOther = ride(restaurant, other, settings);
        return Math.min(toOne, toOther)
                + settings.stopTime().toSeconds()
                + ride(one, other, settings)
                - Math.max(toOne, toOther);
    }

    /**
     * What is on the bike is delivered first, the nearest customer next. Then the rider collects
     * everything at the restaurant of the oldest order. {@code orders} contains the one asked for.
     */
    static double secondsUntil(
            UUID orderId, GeoPoint rider, List<CarriedOrder> orders, TrackingProperties settings) {
        List<CarriedOrder> onTheBike = new ArrayList<>();
        List<CarriedOrder> toCollect = new ArrayList<>();
        orders.forEach(order ->
                (order.status() == OrderStatus.PICKED_UP ? onTheBike : toCollect).add(order));
        // The IDs grow with time.
        toCollect.sort(Comparator.comparing(CarriedOrder::id));

        GeoPoint here = rider;
        double seconds = 0;
        while (true) {
            if (onTheBike.isEmpty()) {
                GeoPoint restaurant = toCollect.getFirst().restaurant();
                seconds += ride(here, restaurant, settings);
                here = restaurant;
                List<CarriedOrder> collected =
                        toCollect.stream()
                                .filter(order -> order.restaurant().equals(restaurant))
                                .toList();
                onTheBike.addAll(collected);
                toCollect.removeAll(collected);
            }
            CarriedOrder next = nearest(here, onTheBike);
            seconds += ride(here, next.customer(), settings);
            if (next.id().equals(orderId)) {
                return seconds;
            }
            seconds += settings.stopTime().toSeconds();
            here = next.customer();
            onTheBike.remove(next);
        }
    }

    private static CarriedOrder nearest(GeoPoint from, List<CarriedOrder> orders) {
        return orders.stream()
                .min(Comparator.comparingDouble(order -> from.kilometresTo(order.customer())))
                .orElseThrow();
    }
}
