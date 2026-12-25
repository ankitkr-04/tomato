package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderAssignments.WaitingRestaurant;
import java.util.List;

/** Who waits and who is free at one moment. See SPEC-0010. */
record Surge(List<WaitingRestaurant> waiting, List<GeoPoint> freeRiders) {

    int waitingOrders() {
        return waiting.stream().mapToInt(WaitingRestaurant::orders).sum();
    }

    /** Around a restaurant, because a full centre and an empty suburb would average out. */
    Surge around(GeoPoint centre, double radiusKm) {
        return new Surge(
                waiting.stream()
                        .filter(restaurant ->
                                centre.kilometresTo(restaurant.position()) <= radiusKm)
                        .toList(),
                freeRiders.stream()
                        .filter(rider -> centre.kilometresTo(rider) <= radiusKm)
                        .toList());
    }

    boolean isAbove(double ordersPerFreeRider) {
        return waitingOrders() > freeRiders.size() * ordersPerFreeRider;
    }
}
