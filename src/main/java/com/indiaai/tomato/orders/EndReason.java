package com.indiaai.tomato.orders;

import java.util.Arrays;
import java.util.Locale;

/** Why an order ended without a delivery. */
public enum EndReason {
    CHANGED_MIND(true),
    CUSTOMER_UNREACHABLE(true),
    ITEM_UNAVAILABLE(false),
    NO_RIDER_FOUND(false),
    RIDER_PROBLEM(false),
    /** Only the system says this, see {@link UnpaidOrders}. */
    NOT_PAID(true),
    OTHER(false),
    NOT_GIVEN(false);

    private final boolean causedByCustomer;

    EndReason(boolean causedByCustomer) {
        this.causedByCustomer = causedByCustomer;
    }

    boolean causedByCustomer() {
        return causedByCustomer;
    }

    /** Never fails: an order must not stay open because a client words its reason differently. */
    static EndReason from(String text) {
        if (text == null || text.isBlank()) {
            return NOT_GIVEN;
        }
        String name = text.strip().toUpperCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(reason -> reason != NOT_PAID && reason.name().equals(name))
                .findFirst()
                .orElse(OTHER);
    }
}
