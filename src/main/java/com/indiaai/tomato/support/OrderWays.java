package com.indiaai.tomato.support;

import com.indiaai.tomato.dispatch.RiderSearches;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.OrderTracking;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrders;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.orders.OrderTracking.StatusEvent;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.riders.LocationStore.LastPosition;
import com.indiaai.tomato.support.DelayRule.Allowed;
import com.indiaai.tomato.support.DelayRule.Verdict;
import com.indiaai.tomato.support.DelayRule.Way;
import com.indiaai.tomato.tracking.Arrivals;
import com.indiaai.tomato.tracking.Arrivals.Arrival;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Collects what the other modules know about the way of an order, and judges its delay. */
@Component
class OrderWays {

    /** {@code arrival} and {@code rider} are null when they are not known. */
    record OrderWay(Progress order, Way way, Arrival arrival, LastPosition rider, Verdict delay) {}

    private final OrderTracking orders;
    private final RiderSearches searches;
    private final LocationStore locations;
    private final Arrivals arrivals;
    private final Allowed allowed;

    OrderWays(
            OrderTracking orders,
            RiderSearches searches,
            LocationStore locations,
            Arrivals arrivals,
            SupportProperties settings) {
        this.orders = orders;
        this.searches = searches;
        this.locations = locations;
        this.arrivals = arrivals;
        this.allowed =
                new Allowed(
                        arrivals.preparation(),
                        settings.findRider(),
                        settings.pickup(),
                        settings.paymentWait());
    }

    /** Five queries, however many orders. The caller opens the transaction. */
    List<OrderWay> read(Collection<UUID> orderIds) {
        if (orderIds.isEmpty()) {
            return List.of();
        }
        List<Progress> read = orders.read(orderIds);
        Map<UUID, Instant> riderAccepted = searches.acceptedAt(orderIds);
        Set<UUID> riderIds =
                read.stream()
                        .map(Progress::riderIdOrNull)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
        Map<UUID, LastPosition> positions =
                riderIds.isEmpty() ? Map.of() : locations.findLast(riderIds);
        CarriedOrders carried = orders.readCarried(riderIds);
        return read.stream()
                .map(order -> {
                    LastPosition rider =
                            order.riderIdOrNull() == null
                                    ? null
                                    : positions.get(order.riderIdOrNull());
                    Arrival arrival =
                            arrivals.expected(order, rider, carried.besides(order)).orElse(null);
                    return toWay(order, riderAccepted.get(order.id()), rider, arrival);
                })
                .toList();
    }

    private OrderWay toWay(
            Progress order,
            Instant riderAcceptedOrNull,
            LastPosition riderOrNull,
            Arrival arrivalOrNull) {
        Instant delivered = timeOf(order, OrderStatus.DELIVERED);
        Way way =
                new Way(
                        order.status(),
                        timeOf(order, OrderStatus.PLACED),
                        order.acceptedAtOrNull(),
                        timeOf(order, OrderStatus.READY),
                        riderAcceptedOrNull,
                        timeOf(order, OrderStatus.PICKED_UP),
                        arrivalOrNull == null ? delivered : arrivalOrNull.at(),
                        arrivals.ride(order),
                        riderOrNull != null && riderOrNull.online(),
                        order.readAt());
        return new OrderWay(order, way, arrivalOrNull, riderOrNull, DelayRule.judge(way, allowed));
    }

    private static Instant timeOf(Progress order, OrderStatus status) {
        return order.events().stream()
                .filter(event -> event.status() == status)
                .map(StatusEvent::at)
                .findFirst()
                .orElse(null);
    }
}
