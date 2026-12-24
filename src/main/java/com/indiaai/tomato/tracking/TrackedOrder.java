package com.indiaai.tomato.tracking;

import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import com.indiaai.tomato.tracking.TrackingState.RiderLocation;

/** An order and the last position of its rider, as read by one refresh. */
record TrackedOrder(Progress order, LastPosition riderOrNull) {

    TrackingState stateAt(OrderStatus status, TrackingProperties settings) {
        return new TrackingState(
                order.id(),
                status,
                riderOrNull == null || status.isFinal()
                        ? null
                        : new RiderLocation(
                                riderOrNull.point().lat(),
                                riderOrNull.point().lng(),
                                riderOrNull.receivedAt()),
                ArrivalRule.estimate(status, order, riderOrNull, settings).orElse(null));
    }
}
