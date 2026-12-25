package com.indiaai.tomato.limits;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** See SPEC-0009. */
@ConfigurationProperties("tomato.limits")
record RateLimitProperties(Limit user, Limit question) {

    /** {@code requests} each {@code per}, after {@code burst} at once. 0 requests: no limit. */
    record Limit(int requests, Duration per, int burst) {

        boolean isOff() {
            return requests == 0;
        }
    }

    RateLimitProperties {
        check(user, "user");
        check(question, "question");
    }

    private static void check(Limit limit, String name) {
        require(limit != null, name + " is missing");
        require(limit.requests() >= 0, name + ".requests must not be negative");
        require(limit.per() != null && limit.per().isPositive(), name + ".per must be positive");
        require(limit.burst() > 0, name + ".burst must be positive");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException("tomato.limits." + message);
        }
    }
}
