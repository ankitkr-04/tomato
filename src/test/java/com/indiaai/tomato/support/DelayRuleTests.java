package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.support.DelayRule.Allowed;
import com.indiaai.tomato.support.DelayRule.MinutesOver;
import com.indiaai.tomato.support.DelayRule.Verdict;
import com.indiaai.tomato.support.DelayRule.Way;
import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Times are minutes after the payment. Kitchen 15, finding a rider 2, pickup 10 and a ride of 20
 * make a promise of 47 minutes.
 */
@Tag("fast")
class DelayRuleTests {

    private static final Instant PAID = Instant.parse("2026-12-25T13:00:00Z");
    private static final Duration RIDE = Duration.ofMinutes(20);
    private static final Allowed ALLOWED =
            new Allowed(minutes(15), minutes(2), minutes(10), minutes(5));

    @ParameterizedTest(name = "{0}: ready {1}, rider {2}, picked up {3}, arrival {4} -> {6} {7}")
    @CsvSource(
            textBlock =
                    """
                    # In time, until a full minute is over.
                    ACCEPTED,  ,   ,   , 35,    true,  0,
                    ACCEPTED,  ,   ,   , 47,    true,  0,
                    ACCEPTED,  ,   ,   , 47.98, true,  0,
                    DELIVERED, 15, 17, 27, 47.98, true, 0,
                    # The kitchen still cooks after 28 minutes: late before the promised time has passed.
                    ACCEPTED,  ,   ,   , 48,    true,  1,  KITCHEN_SLOW
                    # A slow kitchen that the others have made up for.
                    PICKED_UP, 20, 21, 25, 46,  true,  0,
                    READY,     15, ,   , 48,    true,  1,  NO_RIDER_YET
                    READY,     15, 17, , 50,    true,  3,  PICKUP_SLOW
                    READY,     15, 17, , 50,    false, 3,  RIDER_NOT_REPORTING
                    PICKED_UP, 15, 17, 27, 50,  true,  3,  RIDE_SLOW
                    PICKED_UP, 15, 17, 27, 50,  false, 3,  RIDER_NOT_REPORTING
                    # The rider sends nothing, but the kitchen is the cause.
                    PICKED_UP, 40, 41, 45, 65,  false, 18, KITCHEN_SLOW
                    # Two slow steps: the one that is further over its time.
                    PICKED_UP, 20, 40, 45, 65,  true,  18, NO_RIDER_YET
                    PICKED_UP, 36, 57, 60, 80,  true,  33, KITCHEN_SLOW
                    # What is over keeps its reason, also without a position.
                    DELIVERED, 15, 17, 27, 57,  false, 10, RIDE_SLOW
                    DELIVERED, 15, 17, 40, 60,  false, 13, PICKUP_SLOW
                    # There is nothing to be late for.
                    CANCELLED, 40, ,   , ,      true,  0,
                    DELIVERY_FAILED, 40, 50, 60, , true, 0,
                    """)
    void findsTheStepFurthestOverItsTime(
            OrderStatus status,
            Double ready,
            Double riderAccepted,
            Double pickedUp,
            Double arrival,
            boolean riderReports,
            long minutesLate,
            DelayReason reason) {
        Verdict verdict =
                DelayRule.judge(
                        way(status, ready, riderAccepted, pickedUp, arrival, riderReports),
                        ALLOWED);

        assertThat(verdict.minutesLate()).isEqualTo(minutesLate);
        assertThat(verdict.reason()).isEqualTo(reason);
        assertThat(verdict.late()).isEqualTo(minutesLate > 0);
    }

    @Test
    void namesTheMinutesOfEveryStep() {
        Verdict verdict =
                DelayRule.judge(way(OrderStatus.DELIVERED, 20.0, 40.0, 45.0, 66.0, true), ALLOWED);

        assertThat(verdict.over()).isEqualTo(new MinutesOver(5, 18, 0, 1));
        assertThat(verdict.promisedAtOrNull()).isEqualTo(PAID.plus(minutes(47)));
        assertThat(verdict.stillRunning()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"4.9, ", "5.1, WAITING_FOR_PAYMENT"})
    void anUnpaidOrderIsHeldUpButNotLate(double minutesOld, DelayReason reason) {
        Instant placed = PAID.minus(minutes(minutesOld));
        Way way =
                new Way(
                        OrderStatus.PLACED,
                        placed,
                        null,
                        null,
                        null,
                        null,
                        null,
                        RIDE,
                        false,
                        PAID);

        Verdict verdict = DelayRule.judge(way, ALLOWED);

        assertThat(verdict.reason()).isEqualTo(reason);
        assertThat(verdict.late()).isFalse();
    }

    /** The steps add up to the whole way, so one of them must be over its time. */
    @Test
    void aLateOrderAlwaysHasAReasonAndNoOtherOrderHasOne() {
        Random random = new Random(7);
        for (int i = 0; i < 100_000; i++) {
            double ready = random.nextDouble(60);
            double accepted = ready + random.nextDouble(30);
            double pickedUp = accepted + random.nextDouble(30);
            int progress = random.nextInt(5);
            OrderStatus status =
                    switch (progress) {
                        case 0 -> OrderStatus.ACCEPTED;
                        case 1, 2 -> OrderStatus.READY;
                        case 3 -> OrderStatus.PICKED_UP;
                        default -> OrderStatus.DELIVERED;
                    };
            double start =
                    switch (progress) {
                        case 0 -> 0;
                        case 1 -> ready;
                        case 2 -> accepted;
                        default -> pickedUp;
                    };
            double arrival = start + random.nextDouble(60) + (progress < 3 ? 20 : 0);
            Way way =
                    way(
                            status,
                            progress > 0 ? ready : null,
                            progress > 1 ? accepted : null,
                            progress > 2 ? pickedUp : null,
                            arrival,
                            random.nextBoolean());

            Verdict verdict = DelayRule.judge(way, ALLOWED);

            assertThat(verdict.late()).as(way.toString()).isEqualTo(arrival >= 48);
            assertThat(verdict.reason() != null).as(way.toString()).isEqualTo(verdict.late());
        }
    }

    private static Way way(
            OrderStatus status,
            Double ready,
            Double riderAccepted,
            Double pickedUp,
            Double arrival,
            boolean riderReports) {
        return new Way(
                status,
                PAID.minusSeconds(30),
                PAID,
                after(ready),
                after(riderAccepted),
                after(pickedUp),
                after(arrival),
                RIDE,
                riderReports,
                PAID.plus(minutes(90)));
    }

    private static Instant after(Double minutesOrNull) {
        return minutesOrNull == null ? null : PAID.plus(minutes(minutesOrNull));
    }

    private static Duration minutes(double count) {
        return Duration.ofMillis(Math.round(count * 60_000));
    }
}
