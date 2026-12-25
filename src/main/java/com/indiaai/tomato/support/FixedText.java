package com.indiaai.tomato.support;

import com.indiaai.tomato.support.Facts.ArrivalFacts;
import com.indiaai.tomato.support.Facts.DelayFacts;
import com.indiaai.tomato.support.Facts.OrderFacts;
import com.indiaai.tomato.support.Facts.PaymentFacts;

/**
 * Answers without a model: where the order is, when it arrives and why it is late. It cannot read
 * the question, so it always says all of this.
 */
final class FixedText {

    static final String NO_ORDERS = "You have no orders yet.";

    private FixedText() {}

    static String answer(Facts facts) {
        OrderFacts order = facts.order();
        return switch (order.status()) {
            case PLACED ->
                    "The order was placed at "
                            + order.placedAt()
                            + " and is waiting for the payment. The restaurant starts after that.";
            case ACCEPTED ->
                    "The kitchen is preparing the food." + arrival(facts.arrival()) + delay(facts);
            case READY ->
                    (facts.arrival().riderAccepted()
                                    ? "The food is ready and a rider is on the way to the restaurant."
                                    : "The food is ready. We are looking for a rider.")
                            + arrival(facts.arrival())
                            + delay(facts);
            case PICKED_UP ->
                    "The rider picked up the food at "
                            + order.pickedUpAt()
                            + " and is on the way."
                            + arrival(facts.arrival())
                            + delay(facts);
            case DELIVERED ->
                    "The order was delivered at " + order.deliveredAt() + "." + delay(facts);
            case CANCELLED ->
                    "The order was cancelled at " + order.since() + "." + refund(facts.payment());
            case DELIVERY_FAILED -> "The food could not be delivered." + refund(facts.payment());
        };
    }

    private static String arrival(ArrivalFacts arrival) {
        return (arrival.uncertain() ? " It should arrive roughly in " : " It should arrive in ")
                + minutes(arrival.minutesLeft())
                + ", at "
                + arrival.clockTime()
                + ".";
    }

    private static String delay(Facts facts) {
        DelayFacts delay = facts.delay();
        if (!delay.late()) {
            return "";
        }
        boolean over = facts.order().deliveredAt() != null;
        return " It "
                + (over ? "was " : "is ")
                + minutes(delay.minutesLate())
                + " late because "
                + delay.reasonText()
                + ".";
    }

    private static String refund(PaymentFacts payment) {
        if (payment.refundDue()) {
            return " A refund is due.";
        }
        return payment.paid() ? " No refund is due." : " It was not paid.";
    }

    private static String minutes(long count) {
        return count == 1 ? "1 minute" : count + " minutes";
    }
}
