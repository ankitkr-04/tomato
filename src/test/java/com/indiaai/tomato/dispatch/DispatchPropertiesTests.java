package com.indiaai.tomato.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.dispatch.DispatchProperties.Pairing;
import com.indiaai.tomato.dispatch.DispatchProperties.Retry;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("fast")
class DispatchPropertiesTests {

    private static final Duration SECOND = Duration.ofSeconds(1);

    @ParameterizedTest(name = "multiplier {0}: {1}")
    @CsvSource({
        "1.0, 1000 1000 1000 1000 1000 1000",
        "1.5, 1000 1500 2250 3375 5062 7593",
        "2.0, 1000 2000 4000 8000 10000 10000"
    })
    void waitsGrowWithTheMultiplierUpToTheLimit(double multiplier, String expectedMillis) {
        Retry retry = new Retry(SECOND, multiplier, Duration.ofSeconds(10));

        List<String> waits =
                IntStream.range(0, 6)
                        .mapToObj(tries -> String.valueOf(retry.delayAfter(tries).toMillis()))
                        .toList();

        assertThat(String.join(" ", waits)).isEqualTo(expectedMillis);
    }

    /** After about 1,000 doublings the number is larger than a double can hold. */
    @Test
    void anOrderThatWaitsForHoursKeepsTheLongestWait() {
        Retry retry = new Retry(SECOND, 2, Duration.ofSeconds(10));

        assertThat(retry.delayAfter(100_000)).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void refusesValuesThatMakeNoSense() {
        expectRefusal(() -> settings(-1, SECOND, 5, 10), "workers");
        expectRefusal(() -> settings(2, Duration.ZERO, 5, 10), "offer-valid-for");
        expectRefusal(() -> settings(2, null, 5, 10), "offer-valid-for");
        expectRefusal(() -> settings(2, SECOND, 0, 10), "radius-km");
        expectRefusal(() -> settings(2, SECOND, 5, 4.9), "wide-radius-km");
        expectRefusal(() -> new Retry(Duration.ZERO, 1, SECOND), "retry.initial-delay");
        expectRefusal(() -> new Retry(SECOND, 0.9, SECOND), "retry.multiplier");
        expectRefusal(() -> new Retry(SECOND, Double.NaN, SECOND), "retry.multiplier");
        expectRefusal(() -> new Retry(SECOND, 1, Duration.ofMillis(999)), "retry.max-delay");
        expectRefusal(() -> new Pairing(true, Duration.ofMillis(-1), 1), "pairing.max-delay");
        expectRefusal(() -> new Pairing(true, SECOND, -0.1), "pairing.surge-above");
        expectRefusal(() -> new Pairing(true, SECOND, Double.NaN), "pairing.surge-above");
    }

    private static void expectRefusal(Runnable settings, String name) {
        assertThatThrownBy(settings::run)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("tomato.dispatch." + name);
    }

    static DispatchProperties settings(
            int workers, Duration offerValidFor, double radiusKm, double wideRadiusKm) {
        return new DispatchProperties(
                workers,
                Duration.ofMillis(50),
                offerValidFor,
                Duration.ofSeconds(30),
                radiusKm,
                wideRadiusKm,
                Duration.ofSeconds(30),
                new Retry(SECOND, 1, SECOND),
                Duration.ofSeconds(5),
                new Pairing(true, Duration.ofMinutes(6), 1));
    }
}
