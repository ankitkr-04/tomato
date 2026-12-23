package com.indiaai.tomato.orders;

import static com.indiaai.tomato.auth.Role.ADMIN;
import static com.indiaai.tomato.auth.Role.CUSTOMER;
import static com.indiaai.tomato.auth.Role.RESTAURANT;
import static com.indiaai.tomato.auth.Role.RIDER;
import static com.indiaai.tomato.orders.OrderStatus.ACCEPTED;
import static com.indiaai.tomato.orders.OrderStatus.CANCELLED;
import static com.indiaai.tomato.orders.OrderStatus.DELIVERED;
import static com.indiaai.tomato.orders.OrderStatus.DELIVERY_FAILED;
import static com.indiaai.tomato.orders.OrderStatus.PICKED_UP;
import static com.indiaai.tomato.orders.OrderStatus.PLACED;
import static com.indiaai.tomato.orders.OrderStatus.READY;

import com.indiaai.tomato.auth.Role;
import java.util.Map;
import java.util.Set;

/** The transition table of DOM-0001. The database holds the legal pairs too, see V2__orders.sql. */
final class OrderTransitions {

    private record Change(OrderStatus from, OrderStatus to) {}

    private static final Map<Change, Set<Role>> ALLOWED =
            Map.of(
                    // Only a verified payment does this, so no caller may.
                    new Change(PLACED, ACCEPTED), Set.of(),
                    new Change(ACCEPTED, READY), Set.of(RESTAURANT, ADMIN),
                    new Change(READY, PICKED_UP), Set.of(RIDER, ADMIN),
                    new Change(PICKED_UP, DELIVERED), Set.of(RIDER, ADMIN),
                    new Change(PICKED_UP, DELIVERY_FAILED), Set.of(RIDER, ADMIN));

    private OrderTransitions() {}

    static boolean isLegal(OrderStatus from, OrderStatus to) {
        return to == CANCELLED
                ? !CancellationRules.mayCancel(from).isEmpty()
                : ALLOWED.containsKey(new Change(from, to));
    }

    static boolean mayChange(Role role, OrderStatus from, OrderStatus to) {
        return to == CANCELLED
                ? CancellationRules.mayCancel(from).contains(role)
                : ALLOWED.getOrDefault(new Change(from, to), Set.of()).contains(role);
    }

    /** Who may ask again for the status that the order already has. */
    static boolean mayRepeat(Role role, OrderStatus status) {
        return switch (status) {
            case PLACED -> role == CUSTOMER;
            // A restaurant may confirm an order that the payment has accepted already.
            case ACCEPTED, READY -> role == RESTAURANT || role == ADMIN;
            case PICKED_UP, DELIVERED, DELIVERY_FAILED -> role == RIDER || role == ADMIN;
            case CANCELLED -> role != RIDER;
        };
    }
}
