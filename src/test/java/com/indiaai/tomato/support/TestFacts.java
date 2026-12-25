package com.indiaai.tomato.support;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.support.DelayRule.MinutesOver;
import com.indiaai.tomato.support.Facts.ArrivalFacts;
import com.indiaai.tomato.support.Facts.DelayFacts;
import com.indiaai.tomato.support.Facts.OrderFacts;
import com.indiaai.tomato.support.Facts.PaymentFacts;
import com.indiaai.tomato.support.Facts.RecentOrderFacts;
import com.indiaai.tomato.support.Facts.RiderSearchFacts;
import java.util.List;

/** One order at 19:33 in different states, written out as the tools would report it. */
final class TestFacts {

    private static final DelayFacts NOT_LATE =
            new DelayFacts(false, null, "19:50", null, null, null);

    private TestFacts() {}

    static Facts named(String name) {
        return switch (name) {
            case "UNPAID" ->
                    facts(
                            order(OrderStatus.PLACED, "19:25", null, null, null, null, true),
                            nothingToExpect(),
                            new DelayFacts(
                                    false,
                                    null,
                                    null,
                                    DelayReason.WAITING_FOR_PAYMENT,
                                    "the payment has not arrived yet",
                                    null),
                            new PaymentFacts(false, null, false));
            case "COOKING" ->
                    facts(
                            order(OrderStatus.ACCEPTED, "19:26", "19:26", null, null, null, true),
                            arrival(22, "19:55", false, false, null),
                            NOT_LATE,
                            PAID);
            case "NO_RIDER" ->
                    facts(
                            order(OrderStatus.READY, "19:14", "18:51", "19:14", null, null, false),
                            arrival(12, "19:45", true, false, null),
                            late(
                                    17,
                                    "19:28",
                                    DelayReason.NO_RIDER_YET,
                                    "no rider has accepted the order yet",
                                    new MinutesOver(8, 17, 0, 0)),
                            PAID);
            case "RIDER_COMING" ->
                    facts(
                            order(OrderStatus.READY, "19:30", "19:15", "19:30", null, null, false),
                            arrival(14, "19:47", false, true, 1.3),
                            NOT_LATE,
                            PAID);
            case "LATE_ON_THE_WAY" ->
                    facts(
                            order(
                                    OrderStatus.PICKED_UP,
                                    "19:21",
                                    "18:51",
                                    "19:14",
                                    "19:21",
                                    null,
                                    false),
                            arrival(9, "19:42", false, true, 2.1),
                            late(
                                    6,
                                    "19:36",
                                    DelayReason.KITCHEN_SLOW,
                                    "the kitchen took longer than planned",
                                    new MinutesOver(8, 0, 0, 0)),
                            PAID);
            case "DELIVERED" ->
                    facts(
                            order(
                                    OrderStatus.DELIVERED,
                                    "19:31",
                                    "18:51",
                                    "19:04",
                                    "19:12",
                                    "19:31",
                                    false),
                            nothingToExpect(),
                            NOT_LATE,
                            PAID);
            case "CANCELLED_WITH_REFUND" ->
                    facts(
                            order(OrderStatus.CANCELLED, "19:20", "18:51", null, null, null, false),
                            nothingToExpect(),
                            NO_DELAY,
                            new PaymentFacts(true, "18:51", true));
            case "NEVER_PAID" ->
                    facts(
                            order(OrderStatus.CANCELLED, "19:51", null, null, null, null, false),
                            nothingToExpect(),
                            NO_DELAY,
                            new PaymentFacts(false, null, false));
            case "NOT_DELIVERABLE" ->
                    facts(
                            order(
                                    OrderStatus.DELIVERY_FAILED,
                                    "19:31",
                                    "18:51",
                                    "19:04",
                                    "19:12",
                                    null,
                                    false),
                            nothingToExpect(),
                            NO_DELAY,
                            PAID);
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static final PaymentFacts PAID = new PaymentFacts(true, "18:51", false);
    private static final DelayFacts NO_DELAY = new DelayFacts(false, null, null, null, null, null);

    static Facts withMore(Facts facts) {
        return facts.with(new RiderSearchFacts(3, 2, false))
                .with(
                        List.of(
                                new RecentOrderFacts(OrderStatus.PICKED_UP, "18:50", "INR 450.00"),
                                new RecentOrderFacts(
                                        OrderStatus.DELIVERED, "24 Dec 20:15", "INR 320.50")));
    }

    static Facts facts(
            OrderFacts order, ArrivalFacts arrival, DelayFacts delay, PaymentFacts payment) {
        return new Facts(Role.CUSTOMER, "19:33", order, arrival, delay, payment, null, null);
    }

    private static OrderFacts order(
            OrderStatus status,
            String since,
            String accepted,
            String ready,
            String pickedUp,
            String delivered,
            boolean mayCancel) {
        return new OrderFacts(
                status,
                "",
                since,
                "18:50",
                accepted,
                ready,
                pickedUp,
                delivered,
                null,
                "INR 450.00",
                mayCancel,
                0);
    }

    private static ArrivalFacts nothingToExpect() {
        return new ArrivalFacts(false, "UNKNOWN", null, null, null, null, null, null);
    }

    private static ArrivalFacts arrival(
            long minutes, String clock, boolean uncertain, boolean rider, Double distance) {
        return new ArrivalFacts(
                true, null, minutes, clock, uncertain, rider, distance, rider ? 0L : null);
    }

    private static DelayFacts late(
            long minutes, String promised, DelayReason reason, String text, MinutesOver over) {
        return new DelayFacts(true, minutes, promised, reason, text, over);
    }
}
