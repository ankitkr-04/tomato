package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.GeoPoint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The way of an order so far, for tracking and support. */
@Component
public class OrderTracking {

    /** Numbers of one order grow with its changes, because each change holds the lock. */
    public record StatusEvent(long number, OrderStatus status, Instant at) {}

    /**
     * An order as it was at {@code readAt}, by the clock of the database. The rider is the one who
     * has accepted, never one who has only been asked.
     */
    public record Progress(
            UUID id,
            OrderStatus status,
            UUID riderIdOrNull,
            GeoPoint restaurant,
            GeoPoint customer,
            Instant acceptedAtOrNull,
            List<StatusEvent> events,
            Instant readAt) {}

    /** An order that a rider has accepted and not finished. */
    public record CarriedOrder(
            UUID id, OrderStatus status, GeoPoint restaurant, GeoPoint customer) {}

    public record CarriedOrders(Map<UUID, List<CarriedOrder>> byRider) {

        /** Empty when the order has no rider or is the only one. */
        public List<CarriedOrder> besides(Progress order) {
            return order.riderIdOrNull() == null
                    ? List.of()
                    : byRider.getOrDefault(order.riderIdOrNull(), List.of()).stream()
                            .filter(other -> !other.id().equals(order.id()))
                            .toList();
        }
    }

    private final OrderRepository orders;

    OrderTracking(OrderRepository orders) {
        this.orders = orders;
    }

    public void requireVisible(Caller caller, UUID id) {
        if (orders.findVisible(id, caller).isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    public List<Progress> read(Collection<UUID> ids) {
        return orders.findProgress(ids);
    }

    public CarriedOrders readCarried(Collection<UUID> riderIds) {
        return new CarriedOrders(riderIds.isEmpty() ? Map.of() : orders.findCarried(riderIds));
    }
}
