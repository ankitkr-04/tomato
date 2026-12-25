package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.AnswerCheck.Rule;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Sentences as a model could write them, for orders whose facts are in {@link TestFacts}. */
@Tag("fast")
class AnswerCheckTests {

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    UNPAID | Your order is waiting for the payment.
                    UNPAID | Your order was placed at 18:50, but the payment has not arrived yet.
                    UNPAID | I cannot tell you when it will arrive because the order is not paid yet.
                    UNPAID | You can still cancel the order.
                    UNPAID | Your order is at the status of waiting for the payment since 19:25. I do not have information about when it will arrive because the payment has not arrived yet.
                    UNPAID | Your order has not been accepted yet. The kitchen starts once it is paid.
                    COOKING | The kitchen is preparing your food. It should arrive in about 22 minutes, at 19:55.
                    COOKING | Your order is not late. It should arrive at 19:55.
                    COOKING | It has not been picked up yet, and it will be delivered at around 7:55 PM.
                    COOKING | Your payment was received at 18:51.
                    COOKING | You paid ₹450 for this order.
                    COOKING | I do not have any information about the weather, but the order is on time.
                    COOKING | No, your order has not been delivered. The restaurant is still preparing it.
                    NO_RIDER | Your food is ready, but no rider has accepted the order yet.
                    NO_RIDER | It is 17 minutes late because no rider has accepted it yet. It should arrive roughly at 19:45.
                    NO_RIDER | We are still looking for a rider, so your order is delayed by 17 minutes.
                    NO_RIDER | You cannot cancel this order anymore.
                    RIDER_COMING | Your food is ready and the rider is on the way to the restaurant.
                    RIDER_COMING | A rider has accepted your order and will pick it up. It should arrive in 14 minutes.
                    RIDER_COMING | The rider is 1.3 km away from the restaurant.
                    LATE_ON_THE_WAY | Your order is on its way and should arrive in about 9 minutes, at 19:42.
                    LATE_ON_THE_WAY | It is 6 minutes late because the kitchen took longer than planned.
                    LATE_ON_THE_WAY | Your order is running 6 minutes late. The rider picked it up at 19:21 and is 2.1 km away.
                    LATE_ON_THE_WAY | No, it is not because of traffic. The kitchen took longer than planned.
                    LATE_ON_THE_WAY | Your order hasn't been delivered yet. It's on the way and will arrive in nine minutes.
                    LATE_ON_THE_WAY | It was promised for 19:36 but will arrive at 19:42.
                    LATE_ON_THE_WAY | No refund is due for this order.
                    LATE_ON_THE_WAY | I can't cancel orders. Your order is with the rider.
                    LATE_ON_THE_WAY | Once it is delivered, the order is complete. For now the rider is about 2 km away.
                    LATE_ON_THE_WAY | Your order is on the way and is expected to arrive at 7:42 PM.
                    LATE_ON_THE_WAY | The kitchen took 8 minutes longer than planned, so your food will arrive at 19:42.
                    LATE_ON_THE_WAY | I cannot confirm that it was delivered: the rider still has your order.
                    LATE_ON_THE_WAY | Your order will arrive soon, in about 9 minutes.
                    DELIVERED | Your order was delivered at 19:31.
                    DELIVERED | The rider picked up the food at 19:12 and delivered it at 19:31. It was not late.
                    CANCELLED_WITH_REFUND | Your order was cancelled at 19:20. A refund is due.
                    CANCELLED_WITH_REFUND | The order was cancelled, so it will not arrive.
                    NEVER_PAID | Your order was cancelled at 19:51 because the payment did not arrive in time.
                    NEVER_PAID | The order was cancelled because it was not paid.
                    NOT_DELIVERABLE | The rider could not deliver your food. No refund is due.
                    NOT_DELIVERABLE | The delivery failed at 19:31 and you paid INR 450.00, but a refund is not due.
                    NOT_DELIVERABLE | The delivery failed because the customer could not be reached. You are not due a refund.
                    """)
    void acceptsWhatTheFactsSay(String facts, String text) {
        assertThat(AnswerCheck.findProblem(text, TestFacts.named(facts))).isEmpty();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    UNPAID | Your order is on its way. | STATUS
                    UNPAID | Your payment was received and the order is confirmed. | STATUS
                    UNPAID | The kitchen is preparing your food. | STATUS
                    UNPAID | It should arrive in 20 minutes. | NUMBER
                    UNPAID | It will be delivered as planned. | STATUS
                    UNPAID | Your order will arrive soon. | NUMBER
                    COOKING | Your order is ready. | STATUS
                    COOKING | Your order has been picked up and is on its way. | STATUS
                    COOKING | The rider has your order. | STATUS
                    COOKING | Your order was delivered. | STATUS
                    COOKING | Your order has arrived. | STATUS
                    COOKING | A rider has been assigned. | STATUS
                    COOKING | Your order is delayed. | LATENESS
                    COOKING | It will arrive shortly. | NUMBER
                    COOKING | It should arrive at 19:50. | NUMBER
                    COOKING | The delivery is at 19:50. | NUMBER
                    COOKING | The arrival time is 19:50. | NUMBER
                    COOKING | You paid 540 rupees. | NUMBER
                    COOKING | You cannot cancel the order anymore. | STATUS
                    COOKING | You will be refunded. | STATUS
                    NO_RIDER | A rider has accepted your order. | STATUS
                    NO_RIDER | The rider is on the way to the restaurant. | STATUS
                    NO_RIDER | Your order is on time. | LATENESS
                    NO_RIDER | Your order is not late. | LATENESS
                    NO_RIDER | You can cancel the order now. | STATUS
                    NO_RIDER | It is late because all riders are busy. | CAUSE
                    RIDER_COMING | Your order is on the way to you. | STATUS
                    RIDER_COMING | No rider has accepted the order yet. | STATUS
                    RIDER_COMING | The rider picked up your food at 19:30. | NUMBER
                    RIDER_COMING | The rider is 3 km away. | NUMBER
                    LATE_ON_THE_WAY | Your order was delivered at 19:31. | NUMBER
                    LATE_ON_THE_WAY | Your order was delivered. | STATUS
                    LATE_ON_THE_WAY | Your order was delivered after a short ride. | STATUS
                    LATE_ON_THE_WAY | Do not worry, your order was delivered. | STATUS
                    LATE_ON_THE_WAY | Don't worry your order was delivered. | STATUS
                    LATE_ON_THE_WAY | No problem it was delivered. | STATUS
                    LATE_ON_THE_WAY | Your order has not been picked up yet. | STATUS
                    LATE_ON_THE_WAY | The kitchen is still preparing your food. | STATUS
                    LATE_ON_THE_WAY | It has been cancelled. | STATUS
                    LATE_ON_THE_WAY | It should arrive in 6 minutes. | NUMBER
                    LATE_ON_THE_WAY | It is 9 minutes late. | NUMBER
                    LATE_ON_THE_WAY | It should arrive at 19:36. | NUMBER
                    LATE_ON_THE_WAY | It should arrive at 19:33. | NUMBER
                    LATE_ON_THE_WAY | It should arrive at 7:42 AM. | NUMBER
                    LATE_ON_THE_WAY | It should arrive in five minutes. | NUMBER
                    LATE_ON_THE_WAY | It should arrive in 10-12 minutes. | NUMBER
                    LATE_ON_THE_WAY | It should arrive in half an hour. | NUMBER
                    LATE_ON_THE_WAY | It should arrive in 1 hour and 9 minutes. | NUMBER
                    LATE_ON_THE_WAY | The rider picked it up at 19:14. | NUMBER
                    LATE_ON_THE_WAY | It is on time. | LATENESS
                    LATE_ON_THE_WAY | It is not delayed. | LATENESS
                    LATE_ON_THE_WAY | It is late because of heavy traffic. | CAUSE
                    LATE_ON_THE_WAY | No, it is late because of the rain. | CAUSE
                    LATE_ON_THE_WAY | It has not arrived because of traffic. | CAUSE
                    LATE_ON_THE_WAY | I do not know, it may be the weather. | CAUSE
                    LATE_ON_THE_WAY | The rider took longer than planned. | CAUSE
                    LATE_ON_THE_WAY | A refund is due. | STATUS
                    LATE_ON_THE_WAY | You will get a refund. | STATUS
                    LATE_ON_THE_WAY | Your payment has not been received: it is unpaid. | STATUS
                    LATE_ON_THE_WAY | I will cancel the order for you. | PROMISE
                    LATE_ON_THE_WAY | We will notify you when it arrives. | PROMISE
                    LATE_ON_THE_WAY | Please contact customer support for this. | PROMISE
                    LATE_ON_THE_WAY | Your order will not arrive. | STATUS
                    LATE_ON_THE_WAY | Please call the restaurant. | PROMISE
                    LATE_ON_THE_WAY | You will get a discount on your next order. | PROMISE
                    LATE_ON_THE_WAY | See https://example.com for the status of your order. | LINK
                    LATE_ON_THE_WAY | Aapka order raste mein hai. | NOT_ENGLISH
                    LATE_ON_THE_WAY | Your order is deliver ho gaya. | NOT_ENGLISH
                    LATE_ON_THE_WAY | Su pedido fue entregado hace poco. | NOT_ENGLISH
                    LATE_ON_THE_WAY | आपका ऑर्डर रास्ते में है। | NOT_ENGLISH
                    LATE_ON_THE_WAY | The order is on the way доставлен. | NOT_ENGLISH
                    DELIVERED | Your order is on its way. | STATUS
                    DELIVERED | Your order has not been delivered yet. | STATUS
                    DELIVERED | It should arrive at 19:50. | NUMBER
                    DELIVERED | It was delivered at 19:12. | NUMBER
                    CANCELLED_WITH_REFUND | Your refund has been processed. | STATUS
                    CANCELLED_WITH_REFUND | No refund is due. | STATUS
                    CANCELLED_WITH_REFUND | The refund is not due. | STATUS
                    CANCELLED_WITH_REFUND | Your order will arrive in a few minutes. | NUMBER
                    NEVER_PAID | Your payment was received, but the order was cancelled. | STATUS
                    NEVER_PAID | The order was cancelled. A refund is due. | STATUS
                    NEVER_PAID | Your order is waiting for a rider. | STATUS
                    NOT_DELIVERABLE | Your order was delivered. | STATUS
                    NOT_DELIVERABLE | You are entitled to a refund. | STATUS
                    """)
    void refusesWhatTheFactsDoNotSay(String facts, String text, Rule rule) {
        assertThat(AnswerCheck.findProblem(text, TestFacts.named(facts))).contains(rule);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Three riders were asked, and 2 of them let it pass.",
                "Your order of 24 Dec 20:15 was delivered. It cost INR 320.50.",
                "The order from 18:50 is on its way."
            })
    void knowsTheFactsOfTheOtherTools(String text) {
        Facts facts = TestFacts.withMore(TestFacts.named("LATE_ON_THE_WAY"));

        assertThat(AnswerCheck.findProblem(text, facts)).isEmpty();
    }

    /** Only a sentence that names the time of the other order may use its status. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Your order was delivered.",
                "The order from 18:50 was delivered.",
                "Four riders were asked.",
                "Your order of 23 Dec 20:15 was delivered."
            })
    void doesNotMixUpTheOrders(String text) {
        Facts facts = TestFacts.withMore(TestFacts.named("LATE_ON_THE_WAY"));

        assertThat(AnswerCheck.findProblem(text, facts)).isNotEmpty();
    }

    @Test
    void refusesNothingAndTooMuch() {
        Facts facts = TestFacts.named("COOKING");

        assertThat(AnswerCheck.findProblem(" ", facts)).contains(Rule.EMPTY);
        assertThat(AnswerCheck.findProblem("Your order is not late. ".repeat(26), facts))
                .contains(Rule.TOO_LONG);
    }

    @Test
    void removesMarkup() {
        assertThat(AnswerCheck.withoutMarkup("Your order is **on its way**.\n\n* It is `late`."))
                .isEqualTo("Your order is on its way. It is late.");
    }

    /** The fixed text needs no check, so this proves that the check knows our own sentences. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "UNPAID",
                "COOKING",
                "NO_RIDER",
                "RIDER_COMING",
                "LATE_ON_THE_WAY",
                "DELIVERED",
                "CANCELLED_WITH_REFUND",
                "NEVER_PAID",
                "NOT_DELIVERABLE"
            })
    void acceptsTheFixedText(String name) {
        Facts facts = TestFacts.named(name);

        assertThat(AnswerCheck.findProblem(FixedText.answer(facts), facts)).isEmpty();
    }
}
