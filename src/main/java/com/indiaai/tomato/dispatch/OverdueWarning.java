package com.indiaai.tomato.dispatch;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Says that the workers cannot keep up, but not for every single job. */
class OverdueWarning {

    private static final Logger log = LoggerFactory.getLogger(OverdueWarning.class);

    private static final double LIMIT_SECONDS = 5;
    private static final long PAUSE_NANOS = Duration.ofSeconds(10).toNanos();

    private final AtomicLong lastWarning = new AtomicLong(System.nanoTime() - PAUSE_NANOS);

    void check(double secondsOverdue) {
        long last = lastWarning.get();
        long now = System.nanoTime();
        if (secondsOverdue > LIMIT_SECONDS
                && now - last >= PAUSE_NANOS
                && lastWarning.compareAndSet(last, now)) {
            log.warn(
                    "Dispatch is behind: a job was due {} seconds ago", Math.round(secondsOverdue));
        }
    }
}
