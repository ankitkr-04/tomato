package com.indiaai.tomato.tracking;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Refreshes all streams again and again. Spring stops it before the web server, which would
 * otherwise wait for the open streams.
 */
@Component
class TrackingThread implements SmartLifecycle {

    private final Tracker tracker;
    private final OpenStreams streams;
    private final Duration pause;

    private CountDownLatch stopSignal;

    TrackingThread(Tracker tracker, OpenStreams streams, TrackingProperties settings) {
        this.tracker = tracker;
        this.streams = streams;
        this.pause = settings.refreshEvery();
    }

    @Override
    public synchronized void start() {
        if (isRunning()) {
            return;
        }
        streams.acceptNew();
        CountDownLatch signal = new CountDownLatch(1);
        stopSignal = signal;
        if (pause.isPositive()) {
            Thread.ofPlatform().name("tracking").start(() -> work(signal));
        }
    }

    private void work(CountDownLatch signal) {
        try {
            while (!signal.await(pause.toMillis(), TimeUnit.MILLISECONDS)) {
                tracker.refresh();
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /** Does not wait for the thread: it only reads. */
    @Override
    public synchronized void stop() {
        if (!isRunning()) {
            return;
        }
        stopSignal.countDown();
        stopSignal = null;
        streams.closeAll();
    }

    @Override
    public synchronized boolean isRunning() {
        return stopSignal != null;
    }
}
