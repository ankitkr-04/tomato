package com.indiaai.tomato.orders;

import com.indiaai.tomato.common.GeoPoint;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** An order as its callers see it. The idempotency key and the stored request are left out. */
record Order(
        UUID id,
        OrderStatus status,
        BigDecimal total,
        UUID customerId,
        UUID restaurantId,
        GeoPoint restaurantLocation,
        UUID riderId,
        GeoPoint location,
        EndReason reason,
        boolean refundDue,
        Instant createdAt,
        Instant updatedAt) {}
