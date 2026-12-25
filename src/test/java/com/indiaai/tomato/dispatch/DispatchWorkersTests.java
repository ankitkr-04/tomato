package com.indiaai.tomato.dispatch;

import static com.indiaai.tomato.orders.TestOrders.statusOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers.User;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** The only tests with real workers. All others run each step themselves. */
@ApiTest
@Import(TestDispatch.class)
class DispatchWorkersTests {

    @Autowired private TestDispatch dispatch;
    @Autowired private Dispatcher dispatcher;
    @Autowired private DispatchWorkers workersOfTheApplication;

    private DispatchWorkers workers;

    @BeforeEach
    void start() {
        dispatch.startFresh();
        workers =
                new DispatchWorkers(
                        dispatcher,
                        DispatchPropertiesTests.settings(2, Duration.ofSeconds(30), 5, 10));
        workers.start();
    }

    @AfterEach
    void stop() {
        workers.stop();
    }

    @Test
    void anOrderReachesItsCustomerWithoutAnyHelp() {
        User rider = dispatch.riderAt(100);
        UUID order = dispatch.readyOrder();

        await(() -> dispatch.offeredTo(rider).contains(order));
        assertThat(statusOf(dispatch.accept(rider, rider.id(), dispatch.lastOffer(order))))
                .isEqualTo(200);
        dispatch.change(rider, order, "PICKED_UP", 200);
        dispatch.change(rider, order, "DELIVERED", 200);

        assertThat(dispatch.load(rider)).isZero();
    }

    @Test
    void afterStoppingNothingIsOfferedUntilTheNextStart() throws InterruptedException {
        workers.stop();
        assertThat(workers.isRunning()).isFalse();
        User rider = dispatch.riderAt(100);
        UUID order = dispatch.readyOrder();
        // Several times the interval at which the workers look.
        Thread.sleep(300);
        assertThat(dispatch.offeredTo(rider)).isEmpty();

        workers.start();
        await(() -> dispatch.offeredTo(rider).contains(order));
    }

    @Test
    void zeroWorkersSwitchDispatchOff() {
        assertThat(workersOfTheApplication.isRunning()).isFalse();
    }

    private static void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plusSeconds(5);
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as("it never happened").isBefore(deadline);
        }
    }
}
