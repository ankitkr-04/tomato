package com.indiaai.tomato.limits;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Allows each user a burst of requests, which then comes back evenly, one request at a time. It is
 * the algorithm known as GCRA: one number per user instead of a list of requests. Every allowed
 * request books a short slot of time, and a user may be ahead of the clock by one burst of slots.
 * See SPEC-0009.
 */
class RateLimiter {

    private static final long CLEAN_EVERY_NANOS = Duration.ofMinutes(1).toNanos();

    private final long slotNanos;
    private final long maxAheadNanos;
    private final LongSupplier nanoClock;
    private final long startNanos;
    private final AtomicLong nextCleaning = new AtomicLong(CLEAN_EVERY_NANOS);

    /** Until when each user has booked. A time in the past means the same as no entry. */
    private final ConcurrentMap<UUID, Long> bookedUntil = new ConcurrentHashMap<>();

    RateLimiter(RateLimitProperties.Limit limit, LongSupplier nanoClock) {
        slotNanos = limit.per().toNanos() / limit.requests();
        maxAheadNanos = slotNanos * limit.burst();
        this.nanoClock = nanoClock;
        startNanos = nanoClock.getAsLong();
    }

    /** Zero when the request is allowed, otherwise the wait until the next one will be. */
    Duration waitFor(UUID user) {
        long now = nanoClock.getAsLong() - startNanos;
        forgetIdleUsers(now);
        AtomicLong wait = new AtomicLong();
        // compute() is atomic for one user, so parallel requests cannot share a slot.
        bookedUntil.compute(
                user,
                (id, booked) -> {
                    long next = Math.max(booked == null ? now : booked, now) + slotNanos;
                    wait.set(Math.max(0, next - now - maxAheadNanos));
                    return wait.get() == 0 ? Long.valueOf(next) : booked;
                });
        return Duration.ofNanos(wait.get());
    }

    int rememberedUsers() {
        return bookedUntil.size();
    }

    private void forgetIdleUsers(long now) {
        long due = nextCleaning.get();
        // Only the request that moves the date on does the work.
        if (now >= due && nextCleaning.compareAndSet(due, now + CLEAN_EVERY_NANOS)) {
            bookedUntil.values().removeIf(booked -> booked <= now);
        }
    }
}
