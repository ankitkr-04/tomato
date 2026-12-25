package com.indiaai.tomato.support;

import java.time.Duration;
import java.time.Instant;

/** Leaves a failing model alone for a while, so that only one caller waits for its failure. */
final class ModelPause {

    private final Duration first;
    private final Duration longest;
    private Duration next;
    private Instant until = Instant.MIN;

    ModelPause(Duration first, Duration longest) {
        this.first = first;
        this.longest = longest;
        next = first;
    }

    synchronized boolean isOver(Instant now) {
        return !now.isBefore(until);
    }

    /**
     * Ignored while a pause runs. Otherwise ten requests that fail at the same moment would count
     * as ten failures, and the pause would jump to its longest.
     */
    synchronized void failed(Instant now) {
        if (!isOver(now)) {
            return;
        }
        until = now.plus(next);
        Duration doubled = next.multipliedBy(2);
        next = doubled.compareTo(longest) > 0 ? longest : doubled;
    }

    synchronized void succeeded() {
        until = Instant.MIN;
        next = first;
    }
}
