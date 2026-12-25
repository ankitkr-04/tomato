package com.indiaai.tomato.orders;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.common.OpenTransaction;
import com.indiaai.tomato.orders.OrderRepository.Pickup;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What dispatch may do to an order: lock it and give it a rider. And what it may know of others.
 */
@Component
public class OrderAssignments {

    public record LockedOrder(
            boolean needsRider, UUID restaurantId, GeoPoint restaurant, GeoPoint customer) {}

    /** An order that a rider has accepted and not picked up yet. */
    public record CollectedOrder(UUID id, UUID riderId, GeoPoint customer) {}

    public record WaitingRestaurant(UUID id, GeoPoint position, int orders) {}

    private final OrderRepository orders;

    OrderAssignments(OrderRepository orders) {
        this.orders = orders;
    }

    /** Nobody else can change the order until the transaction ends. */
    public LockedOrder lock(UUID id) {
        OpenTransaction.require();
        Pickup pickup = orders.lockForDispatch(id).orElseThrow();
        boolean needsRider = pickup.status() == OrderStatus.READY && pickup.riderIdOrNull() == null;
        return new LockedOrder(
                needsRider, pickup.restaurantId(), pickup.restaurant(), pickup.customer());
    }

    public void assign(UUID id, UUID riderId) {
        OpenTransaction.require();
        if (orders.assignRider(id, riderId) != 1) {
            throw new IllegalStateException("Order " + id + " is not waiting for a rider");
        }
    }

    public List<CollectedOrder> findCollected(UUID restaurantId) {
        return orders.findCollected(restaurantId);
    }

    /** Those of the given orders that still wait for a rider, counted for each restaurant. */
    public List<WaitingRestaurant> countWaiting(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : orders.countWaiting(ids);
    }
}
