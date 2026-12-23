package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Role;
import java.util.Set;

/**
 * Who may cancel an order, and who bears the loss when it ends without a delivery. The rules, and
 * what else changes with them, are in ADR-0013.
 */
final class CancellationRules {

    private CancellationRules() {}

    /** Empty when an order with this status cannot be cancelled at all. */
    static Set<Role> mayCancel(OrderStatus status) {
        return switch (status) {
            case PLACED, ACCEPTED -> Set.of(Role.CUSTOMER, Role.RESTAURANT, Role.ADMIN);
            case READY -> Set.of(Role.ADMIN);
            case PICKED_UP, DELIVERED, CANCELLED, DELIVERY_FAILED -> Set.of();
        };
    }

    /** Whoever causes the end bears the loss, so only the customer's own doing costs the refund. */
    static boolean refundDue(OrderStatus before, Role endedBy, EndReason reason) {
        if (before == OrderStatus.PLACED) {
            return false;
        }
        return switch (endedBy) {
            case CUSTOMER -> false;
            // Whatever reason it names: a restaurant must not be able to shift its loss.
            case RESTAURANT -> true;
            case RIDER, ADMIN -> !reason.causedByCustomer();
        };
    }
}
