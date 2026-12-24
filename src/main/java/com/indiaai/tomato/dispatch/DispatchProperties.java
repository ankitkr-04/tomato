package com.indiaai.tomato.dispatch;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** See SPEC-0004. */
@ConfigurationProperties("tomato.dispatch")
record DispatchProperties(
        int workers,
        Duration pollEvery,
        Duration offerValidFor,
        Duration askAgainAfter,
        double radiusKm,
        double wideRadiusKm,
        Duration widenAfter,
        Retry retry,
        Duration pauseAfterError) {

    private static final String NAME = "tomato.dispatch.";

    DispatchProperties {
        require(workers >= 0, "workers must not be negative");
        requirePositive(pollEvery, "poll-every");
        requirePositive(offerValidFor, "offer-valid-for");
        requirePositive(askAgainAfter, "ask-again-after");
        requirePositive(widenAfter, "widen-after");
        requirePositive(pauseAfterError, "pause-after-error");
        require(radiusKm > 0, "radius-km must be positive");
        require(wideRadiusKm >= radiusKm, "wide-radius-km must not be below radius-km");
        require(retry != null, "retry is missing");
    }

    /** How long an order waits before the next search while no rider is free. */
    record Retry(Duration initialDelay, double multiplier, Duration maxDelay) {

        Retry {
            requirePositive(initialDelay, "retry.initial-delay");
            require(multiplier >= 1, "retry.multiplier must be at least 1");
            requirePositive(maxDelay, "retry.max-delay");
            require(
                    maxDelay.compareTo(initialDelay) >= 0,
                    "retry.max-delay must not be below retry.initial-delay");
        }

        /** Always the same with a multiplier of 1, growing with a larger one. */
        Duration delayAfter(int tries) {
            double millis = initialDelay.toMillis() * Math.pow(multiplier, tries);
            return Duration.ofMillis((long) Math.min(millis, (double) maxDelay.toMillis()));
        }
    }

    private static void requirePositive(Duration duration, String setting) {
        require(duration != null && duration.isPositive(), setting + " must be positive");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(NAME + message);
        }
    }
}
