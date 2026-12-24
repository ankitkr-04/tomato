package com.indiaai.tomato.dispatch;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Threads that run dispatch steps, outside of any request. Started and stopped with Spring. */
@Component
class DispatchWorkers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorkers.class);

    /** Longer than a step can wait for a lock. */
    private static final int STOP_SECONDS = 10;

    private final Dispatcher dispatcher;
    private final DispatchProperties properties;

    private ExecutorService threads;
    private CountDownLatch stopSignal;

    DispatchWorkers(Dispatcher dispatcher, DispatchProperties properties) {
        this.dispatcher = dispatcher;
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        if (isRunning() || properties.workers() == 0) {
            return;
        }
        CountDownLatch signal = new CountDownLatch(1);
        stopSignal = signal;
        threads =
                Executors.newFixedThreadPool(
                        properties.workers(), Thread.ofPlatform().name("dispatch-", 1).factory());
        for (int worker = 0; worker < properties.workers(); worker++) {
            threads.execute(() -> work(signal));
        }
    }

    private void work(CountDownLatch signal) {
        Duration pause = Duration.ZERO;
        while (!stopped(signal, pause)) {
            try {
                pause = dispatcher.runNextStep() ? Duration.ZERO : properties.pollEvery();
            } catch (RuntimeException exception) {
                // Such as a database that is restarting. The worker must survive it.
                log.error("Dispatch cannot work at the moment", exception);
                pause = properties.pauseAfterError();
            }
        }
    }

    private static boolean stopped(CountDownLatch signal, Duration pause) {
        try {
            return signal.await(pause.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    /** Lets each worker finish its step. If that takes too long, the database rolls it back. */
    @Override
    public synchronized void stop() {
        if (!isRunning()) {
            return;
        }
        stopSignal.countDown();
        threads.shutdown();
        try {
            if (!threads.awaitTermination(STOP_SECONDS, TimeUnit.SECONDS)) {
                threads.shutdownNow();
            }
        } catch (InterruptedException _) {
            threads.shutdownNow();
            Thread.currentThread().interrupt();
        }
        threads = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return threads != null;
    }
}
