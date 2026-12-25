package com.indiaai.tomato.tracking;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** See SPEC-0005. */
@ConfigurationProperties("tomato.tracking")
record TrackingProperties(
        Duration refreshEvery,
        Duration keepaliveEvery,
        int maxStreams,
        int maxStreamsPerUser,
        Duration maxDuration,
        double roadFactor,
        double speedKmh,
        Duration preparation,
        Duration stopTime,
        Duration resendArrivalAfter) {

    TrackingProperties {
        requireNotNegative(refreshEvery, "refresh-every");
        requirePositive(keepaliveEvery, "keepalive-every");
        require(maxStreams > 0, "max-streams must be positive");
        require(maxStreamsPerUser > 0, "max-streams-per-user must be positive");
        requirePositive(maxDuration, "max-duration");
        require(roadFactor >= 1, "road-factor must be at least 1");
        require(speedKmh > 0, "speed-kmh must be positive");
        requireNotNegative(preparation, "preparation");
        requireNotNegative(stopTime, "stop-time");
        requirePositive(resendArrivalAfter, "resend-arrival-after");
    }

    private static void requirePositive(Duration duration, String setting) {
        require(duration != null && duration.isPositive(), setting + " must be positive");
    }

    private static void requireNotNegative(Duration duration, String setting) {
        require(duration != null && !duration.isNegative(), setting + " must not be negative");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException("tomato.tracking." + message);
        }
    }
}
