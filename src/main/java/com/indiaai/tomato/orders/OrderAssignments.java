package com.indiaai.tomato.orders;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.common.OpenTransaction;
import com.indiaai.tomato.orders.OrderRepository.Pickup;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What dispatch may do to an order: lock it and give it a rider. */
@Component
public class OrderAssignments {

    public record LockedOrder(boolean needsRider, GeoPoint restaurant) {}

    private final OrderRepository orders;

    OrderAssignments(OrderRepository orders) {
        this.orders = orders;
    }

    /** Nobody else can change the order until the transaction ends. */
    public LockedOrder lock(UUID id) {
        OpenTransaction.require();
        Pickup pickup = orders.lockForDispatch(id).orElseThrow();
        boolean needsRider = pickup.status() == OrderStatus.READY && pickup.riderIdOrNull() == null;
        return new LockedOrder(needsRider, pickup.restaurant());
    }

    public void assign(UUID id, UUID riderId) {
        OpenTransaction.require();
        if (orders.assignRider(id, riderId) != 1) {
            throw new IllegalStateException("Order " + id + " is not waiting for a rider");
        }
    }
}
