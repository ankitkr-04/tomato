package com.indiaai.tomato.orders;

/** See DOM-0001. */
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED,
    DELIVERY_FAILED;

    /** The last status of an order. */
    public boolean isFinal() {
        return switch (this) {
            case PLACED, ACCEPTED, READY, PICKED_UP -> false;
            case DELIVERED, CANCELLED, DELIVERY_FAILED -> true;
        };
    }

    boolean endsEarly() {
        return this == CANCELLED || this == DELIVERY_FAILED;
    }

    boolean needsRider() {
        return this == PICKED_UP || this == DELIVERED || this == DELIVERY_FAILED;
    }
}
