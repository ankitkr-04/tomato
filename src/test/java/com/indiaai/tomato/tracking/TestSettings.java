package com.indiaai.tomato.tracking;

import java.time.Duration;

/** The values of SPEC-0005, written out, so that a changed default does not change the tests. */
final class TestSettings {

    static final TrackingProperties DEFAULTS =
            new TrackingProperties(
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(15),
                    2000,
                    300,
                    Duration.ofHours(2),
                    1.4,
                    20,
                    Duration.ofMinutes(15),
                    Duration.ofMinutes(2),
                    Duration.ofSeconds(30));

    private TestSettings() {}
}
