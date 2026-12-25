package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("fast")
class ModelPauseTests {

    private final ModelPause pause = new ModelPause(Duration.ofSeconds(30), Duration.ofMinutes(10));
    private Instant now = Instant.parse("2026-12-25T13:00:00Z");

    @Test
    void doublesUpToTheLongest() {
        for (int seconds : new int[] {30, 60, 120, 240, 480, 600, 600}) {
            pause.failed(now);

            assertThat(pause.isOver(now.plusSeconds(seconds).minusMillis(1))).isFalse();
            now = now.plusSeconds(seconds);
            assertThat(pause.isOver(now)).as("after %s seconds", seconds).isTrue();
        }
    }

    @Test
    void startsAnewAfterASuccess() {
        pause.failed(now);
        now = now.plusSeconds(30);
        pause.failed(now);

        pause.succeeded();
        assertThat(pause.isOver(now)).isTrue();

        pause.failed(now);
        assertThat(pause.isOver(now.plusSeconds(30))).isTrue();
    }

    @Test
    void failuresAtTheSameMomentCountOnce() {
        for (int i = 0; i < 10; i++) {
            pause.failed(now.plusMillis(i));
        }

        assertThat(pause.isOver(now.plusSeconds(30))).isTrue();
        pause.failed(now.plusSeconds(30));
        assertThat(pause.isOver(now.plusSeconds(90))).isTrue();
    }
}
