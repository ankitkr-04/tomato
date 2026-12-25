package com.indiaai.tomato.limits;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.limits.RateLimitProperties.Limit;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 10 requests a second after a burst of 5: a free place comes back every 100 ms. */
@Tag("fast")
class RateLimiterTests {

    private static final Limit LIMIT = new Limit(10, Duration.ofSeconds(1), 5);
    private static final UUID USER = UUID.randomUUID();

    // System.nanoTime() may start anywhere, also below zero.
    private long now = Long.MAX_VALUE - 1000;
    private final RateLimiter limiter = new RateLimiter(LIMIT, () -> now);

    @Test
    void allowsTheBurstThenOneRequestAfterTheOther() {
        assertThat(allowedOf(20)).isEqualTo(5);
        assertThat(limiter.waitFor(USER)).isEqualTo(Duration.ofMillis(100));

        advance(99);
        assertThat(limiter.waitFor(USER)).isEqualTo(Duration.ofMillis(1));
        advance(1);
        assertThat(allowedOf(20)).isEqualTo(1);
        advance(250);
        assertThat(allowedOf(20)).isEqualTo(2);
    }

    /** With a counter for each full second, ten could pass at its end and ten at the next start. */
    @Test
    void neverAllowsMoreThanBurstAndRateTogether() {
        int allowed = 0;
        for (int step = 0; step < 1000; step++) {
            allowed += allowedOf(3);
            advance(1);
        }

        assertThat(allowed).isEqualTo(5 + 9);
    }

    @Test
    void aSteadyClientBelowTheRateIsNeverRefused() {
        for (int request = 0; request < 1000; request++) {
            assertThat(limiter.waitFor(USER)).isZero();
            advance(100);
        }
    }

    /** After 30 seconds the user is still remembered, after an hour no longer. */
    @ParameterizedTest(name = "{0} seconds")
    @ValueSource(ints = {30, 3600})
    void aRestGivesBackOneBurstAndNoMore(int seconds) {
        allowedOf(5);
        advance(Duration.ofSeconds(seconds).toMillis());

        assertThat(allowedOf(20)).isEqualTo(5);
    }

    @Test
    void usersDoNotShareALimit() {
        allowedOf(20);

        assertThat(limiter.waitFor(UUID.randomUUID())).isZero();
    }

    @Test
    void forgetsOnlyUsersWithoutABookedSlot() {
        RateLimiter slow = new RateLimiter(new Limit(1, Duration.ofMinutes(5), 1), () -> now);
        slow.waitFor(USER);
        advance(Duration.ofMinutes(4).toMillis());
        slow.waitFor(UUID.randomUUID());
        assertThat(slow.rememberedUsers()).isEqualTo(2);
        assertThat(slow.waitFor(USER)).isEqualTo(Duration.ofMinutes(1));

        advance(Duration.ofMinutes(2).toMillis());
        slow.waitFor(UUID.randomUUID());

        assertThat(slow.rememberedUsers()).as("the first is forgotten").isEqualTo(2);
        assertThat(slow.waitFor(USER)).isZero();
    }

    /** The clock stands still, so every request more than the burst would be a mistake. */
    @Test
    void parallelRequestsNeverPassTogether() throws InterruptedException {
        RateLimiter wide = new RateLimiter(new Limit(1, Duration.ofSeconds(1), 1000), () -> 0L);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        List<Thread> clients = new ArrayList<>();
        for (int client = 0; client < 8; client++) {
            clients.add(
                    Thread.ofPlatform()
                            .start(() -> {
                                awaitQuietly(start);
                                for (int request = 0; request < 5000; request++) {
                                    if (wide.waitFor(USER).isZero()) {
                                        allowed.incrementAndGet();
                                    }
                                }
                            }));
        }
        start.countDown();
        for (Thread client : clients) {
            client.join();
        }

        assertThat(allowed).hasValue(1000);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private int allowedOf(int requests) {
        int allowed = 0;
        for (int request = 0; request < requests; request++) {
            if (limiter.waitFor(USER).isZero()) {
                allowed++;
            }
        }
        return allowed;
    }

    private void advance(long millis) {
        now += Duration.ofMillis(millis).toNanos();
    }
}
