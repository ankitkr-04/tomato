package com.indiaai.tomato.support;

/**
 * What holds an order up. The first text is for a step that still runs, the second for a past one.
 */
enum DelayReason {
    KITCHEN_SLOW(
            "the kitchen is taking longer than planned", "the kitchen took longer than planned"),
    NO_RIDER_YET(
            "no rider has accepted the order yet",
            "the search for a rider took longer than planned"),
    PICKUP_SLOW(
            "the rider is taking longer than planned to pick up the food",
            "the rider took longer than planned to pick up the food"),
    RIDE_SLOW(
            "the ride to the customer is taking longer than planned",
            "the ride to the customer took longer than planned"),
    RIDER_NOT_REPORTING(
            "the rider is taking longer than planned and has not sent a position for more than a minute",
            "the rider sent no position"),
    WAITING_FOR_PAYMENT("the payment has not arrived yet", "the payment arrived late");

    private final String present;
    private final String past;

    DelayReason(String present, String past) {
        this.present = present;
        this.past = past;
    }

    String text(boolean stillRunning) {
        return stillRunning ? present : past;
    }
}
