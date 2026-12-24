package com.indiaai.tomato.tracking;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("fast")
class TrackingPropertiesTests {

    private static final Duration SECOND = Duration.ofSeconds(1);

    @Test
    void refusesValuesThatMakeNoSense() {
        expectRefusal(SECOND.negated(), SECOND, 1, 1, SECOND, 1, 1, SECOND, "refresh-every");
        expectRefusal(null, SECOND, 1, 1, SECOND, 1, 1, SECOND, "refresh-every");
        expectRefusal(SECOND, Duration.ZERO, 1, 1, SECOND, 1, 1, SECOND, "keepalive-every");
        expectRefusal(SECOND, SECOND, 0, 1, SECOND, 1, 1, SECOND, "max-streams ");
        expectRefusal(SECOND, SECOND, 1, 0, SECOND, 1, 1, SECOND, "max-streams-per-user");
        expectRefusal(SECOND, SECOND, 1, 1, Duration.ZERO, 1, 1, SECOND, "max-duration");
        expectRefusal(SECOND, SECOND, 1, 1, SECOND, 0.9, 1, SECOND, "road-factor");
        expectRefusal(SECOND, SECOND, 1, 1, SECOND, Double.NaN, 1, SECOND, "road-factor");
        expectRefusal(SECOND, SECOND, 1, 1, SECOND, 1, 0, SECOND, "speed-kmh");
        expectRefusal(SECOND, SECOND, 1, 1, SECOND, 1, 1, SECOND.negated(), "preparation");
    }

    private static void expectRefusal(
            Duration refresh,
            Duration keepalive,
            int maxStreams,
            int maxStreamsPerUser,
            Duration maxDuration,
            double roadFactor,
            double speedKmh,
            Duration preparation,
            String name) {
        assertThatThrownBy(() ->
                        new TrackingProperties(
                                refresh,
                                keepalive,
                                maxStreams,
                                maxStreamsPerUser,
                                maxDuration,
                                roadFactor,
                                speedKmh,
                                preparation,
                                SECOND))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("tomato.tracking." + name);
    }
}
