package com.indiaai.tomato.tracking;

import com.indiaai.tomato.orders.OrderStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * What every event contains. {@code riderLocation} is null while no rider has accepted, {@code eta}
 * while the order is not paid, and both after the end.
 */
record TrackingState(UUID orderId, OrderStatus status, RiderLocation riderLocation, Eta eta) {

    record RiderLocation(double lat, double lng, Instant receivedAt) {}

    record Eta(long seconds, Instant arrivesAt, boolean uncertain) {}
}
