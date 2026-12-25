package com.indiaai.tomato.support;

import com.indiaai.tomato.orders.OrderStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Whether an order is late, and which step causes it. This rule may change, see ADR-0011; the table
 * is in SPEC-0007.
 */
final class DelayRule {

    private static final Duration LATE_FROM = Duration.ofMinutes(1);

    private DelayRule() {}

    /** How long each step may take before it counts as slow. */
    record Allowed(Duration kitchen, Duration findRider, Duration pickup, Duration paymentWait) {}

    /**
     * What has happened so far. A time is null while its step has not ended. {@code arrivalOrNull}
     * is the real arrival, or the one that tracking expects now.
     */
    record Way(
            OrderStatus status,
            Instant placedAt,
            Instant acceptedAt,
            Instant readyAt,
            Instant riderAcceptedAt,
            Instant pickedUpAt,
            Instant arrivalOrNull,
            Duration ride,
            boolean riderReports,
            Instant now) {}

    /** Whole minutes above the allowed time, 0 for a step in time. */
    record MinutesOver(long kitchen, long findRider, long pickup, long ride) {

        static final MinutesOver NOTHING = new MinutesOver(0, 0, 0, 0);
    }

    /** The reason is null when nothing holds the order up. */
    record Verdict(
            Instant promisedAtOrNull,
            long minutesLate,
            DelayReason reason,
            boolean stillRunning,
            MinutesOver over) {

        static final Verdict NOTHING = new Verdict(null, 0, null, false, MinutesOver.NOTHING);

        boolean late() {
            return minutesLate > 0;
        }
    }

    static Verdict judge(Way way, Allowed allowed) {
        return switch (way.status()) {
            case PLACED ->
                    way.placedAt().plus(allowed.paymentWait()).isBefore(way.now())
                            ? new Verdict(
                                    null,
                                    0,
                                    DelayReason.WAITING_FOR_PAYMENT,
                                    true,
                                    MinutesOver.NOTHING)
                            : Verdict.NOTHING;
            case ACCEPTED, READY, PICKED_UP, DELIVERED -> judgePaid(way, allowed);
            // There is no arrival to compare with.
            case CANCELLED, DELIVERY_FAILED -> Verdict.NOTHING;
        };
    }

    private static Verdict judgePaid(Way way, Allowed allowed) {
        Instant arrival = way.arrivalOrNull();
        // The running step ends where the ride begins, by the same estimate that tracking shows.
        Instant rideStart = arrival.minus(way.ride());
        Instant kitchenEnd = orElse(way.readyAt(), rideStart);
        Instant searchEnd = orElse(way.riderAcceptedAt(), rideStart);
        Instant pickupEnd = orElse(way.pickedUpAt(), rideStart);

        Duration kitchen = over(way.acceptedAt(), kitchenEnd, allowed.kitchen());
        Duration findRider = over(kitchenEnd, searchEnd, allowed.findRider());
        Duration pickup = over(searchEnd, pickupEnd, allowed.pickup());
        Duration ride = over(pickupEnd, arrival, way.ride());

        Instant promised =
                way.acceptedAt()
                        .plus(allowed.kitchen())
                        .plus(allowed.findRider())
                        .plus(allowed.pickup())
                        .plus(way.ride());
        MinutesOver minutes =
                new MinutesOver(
                        kitchen.toMinutes(),
                        findRider.toMinutes(),
                        pickup.toMinutes(),
                        ride.toMinutes());
        Duration late = Duration.between(promised, arrival);
        if (late.compareTo(LATE_FROM) < 0) {
            return new Verdict(promised, 0, null, false, minutes);
        }

        DelayReason reason = DelayReason.KITCHEN_SLOW;
        Duration most = kitchen;
        boolean running = way.readyAt() == null;
        if (findRider.compareTo(most) > 0) {
            reason = DelayReason.NO_RIDER_YET;
            most = findRider;
            running = way.riderAcceptedAt() == null;
        }
        if (pickup.compareTo(most) > 0) {
            reason = DelayReason.PICKUP_SLOW;
            most = pickup;
            running = way.pickedUpAt() == null;
        }
        if (ride.compareTo(most) > 0) {
            reason = DelayReason.RIDE_SLOW;
            running = way.status() != OrderStatus.DELIVERED;
        }
        boolean riderIsBusyWithIt =
                running && (reason == DelayReason.PICKUP_SLOW || reason == DelayReason.RIDE_SLOW);
        if (riderIsBusyWithIt && !way.riderReports()) {
            reason = DelayReason.RIDER_NOT_REPORTING;
        }
        return new Verdict(promised, late.toMinutes(), reason, running, minutes);
    }

    private static Instant orElse(Instant timeOrNull, Instant other) {
        return Optional.ofNullable(timeOrNull).orElse(other);
    }

    /** Never negative. */
    private static Duration over(Instant start, Instant end, Duration allowed) {
        Duration over = Duration.between(start, end).minus(allowed);
        return over.isNegative() ? Duration.ZERO : over;
    }
}
