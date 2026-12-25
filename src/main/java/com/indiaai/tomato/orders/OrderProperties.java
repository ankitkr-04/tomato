package com.indiaai.tomato.orders;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code unpaidFor}: how long an order may wait for its payment. Zero is for ever. */
@ConfigurationProperties("tomato.orders")
record OrderProperties(BigDecimal defaultTotal, Duration unpaidFor, Duration unpaidCheckEvery) {

    OrderProperties {
        require(
                defaultTotal != null && defaultTotal.signum() > 0,
                "default-total must be positive");
        require(unpaidFor != null && !unpaidFor.isNegative(), "unpaid-for must not be negative");
        require(
                unpaidCheckEvery != null && unpaidCheckEvery.isPositive(),
                "unpaid-check-every must be positive");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException("tomato.orders." + message);
        }
    }
}
