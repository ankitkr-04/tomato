package com.indiaai.tomato.support;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.dispatch.RiderSearches;
import com.indiaai.tomato.dispatch.RiderSearches.RiderSearch;
import com.indiaai.tomato.orders.EndReason;
import com.indiaai.tomato.orders.OrderQuestions;
import com.indiaai.tomato.orders.OrderQuestions.OrderDetails;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.payments.PaymentQuestions;
import com.indiaai.tomato.support.DelayRule.Verdict;
import com.indiaai.tomato.support.DelayRule.Way;
import com.indiaai.tomato.support.Facts.ArrivalFacts;
import com.indiaai.tomato.support.Facts.DelayFacts;
import com.indiaai.tomato.support.Facts.OrderFacts;
import com.indiaai.tomato.support.Facts.PaymentFacts;
import com.indiaai.tomato.support.Facts.RecentOrderFacts;
import com.indiaai.tomato.support.Facts.RiderSearchFacts;
import com.indiaai.tomato.support.OrderWays.OrderWay;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Runs the tools for the caller. The tools cannot be pointed at another person, because the caller
 * comes from the token and the order has been checked against it.
 */
@Component
class FactReader {

    private static final int RECENT_ORDERS = 5;
    private static final int SECONDS_PER_MINUTE = 60;
    private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter OTHER_DAY =
            DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

    private final OrderQuestions orders;
    private final PaymentQuestions payments;
    private final RiderSearches searches;
    private final OrderWays ways;
    private final ZoneId timeZone;
    private final Snapshot snapshot;

    FactReader(
            OrderQuestions orders,
            PaymentQuestions payments,
            RiderSearches searches,
            OrderWays ways,
            SupportProperties settings,
            Snapshot snapshot) {
        this.orders = orders;
        this.payments = payments;
        this.searches = searches;
        this.ways = ways;
        this.timeZone = settings.timeZone();
        this.snapshot = snapshot;
    }

    /** Empty when there is no such order for this caller. */
    Optional<Facts> read(Caller caller, UUID orderId) {
        return snapshot.read(() ->
                orders.find(caller, orderId)
                        .map(order -> {
                            OrderWay way = ways.read(List.of(orderId)).getFirst();
                            Instant now = way.order().readAt();
                            return new Facts(
                                    caller.role(),
                                    time(now, now),
                                    order(caller, order, way),
                                    arrival(way),
                                    delay(way),
                                    payment(order, now),
                                    null,
                                    null);
                        }));
    }

    Facts addRiderSearch(Facts facts, UUID orderId) {
        RiderSearch search = searches.of(orderId);
        return facts.with(
                new RiderSearchFacts(
                        search.asked(),
                        search.passed(),
                        Boolean.TRUE.equals(facts.arrival().riderAccepted())));
    }

    Facts addRecentOrders(Facts facts, Caller customer) {
        Instant now = Instant.now();
        return facts.with(
                orders.recentOf(customer.id(), RECENT_ORDERS).stream()
                        .map(order ->
                                new RecentOrderFacts(
                                        order.status(),
                                        time(order.createdAt(), now),
                                        amount(order.total())))
                        .toList());
    }

    private OrderFacts order(Caller caller, OrderDetails order, OrderWay orderWay) {
        Way way = orderWay.way();
        Instant now = way.now();
        boolean isCustomer = caller.role() == Role.CUSTOMER;
        Instant lastChange = orderWay.order().events().getLast().at();
        return new OrderFacts(
                order.status(),
                meaning(order.status(), way.riderAcceptedAt() != null),
                time(lastChange, now),
                time(order.createdAt(), now),
                time(way.acceptedAt(), now),
                time(way.readyAt(), now),
                time(way.pickedUpAt(), now),
                order.status() == OrderStatus.DELIVERED ? time(lastChange, now) : null,
                order.endReasonOrNull() == null ? null : text(order.endReasonOrNull()),
                amount(order.total()),
                order.callerMayCancel(),
                isCustomer ? orders.otherUnfinished(caller.id(), order.id()) : 0);
    }

    private ArrivalFacts arrival(OrderWay orderWay) {
        Way way = orderWay.way();
        if (orderWay.arrival() == null) {
            String note =
                    way.status().isFinal()
                            ? "NOTHING TO EXPECT, the order has ended"
                            : "UNKNOWN, do not estimate: the order is not paid yet";
            return new ArrivalFacts(false, note, null, null, null, null, null, null);
        }
        GeoPoint goal =
                way.status() == OrderStatus.PICKED_UP
                        ? orderWay.order().customer()
                        : orderWay.order().restaurant();
        boolean hasPosition = orderWay.rider() != null;
        long minutes =
                Math.max(1, Math.round((double) orderWay.arrival().seconds() / SECONDS_PER_MINUTE));
        return new ArrivalFacts(
                true,
                null,
                minutes,
                // From the rounded minutes, or "10:40", "in 11 minutes" and "at 10:50" could meet.
                time(way.now().plus(Duration.ofMinutes(minutes)), way.now()),
                orderWay.arrival().uncertain(),
                orderWay.order().riderIdOrNull() != null,
                hasPosition ? oneDecimal(orderWay.rider().point().kilometresTo(goal)) : null,
                hasPosition
                        ? Math.max(
                                0,
                                Duration.between(orderWay.rider().receivedAt(), way.now())
                                        .toMinutes())
                        : null);
    }

    private DelayFacts delay(OrderWay orderWay) {
        Verdict verdict = orderWay.delay();
        return new DelayFacts(
                verdict.late(),
                verdict.late() ? verdict.minutesLate() : null,
                time(verdict.promisedAtOrNull(), orderWay.way().now()),
                verdict.reason(),
                verdict.reason() == null ? null : verdict.reason().text(verdict.stillRunning()),
                verdict.late() ? verdict.over() : null);
    }

    private PaymentFacts payment(OrderDetails order, Instant now) {
        Instant paidAt = payments.paidAt(order.id()).orElse(null);
        return new PaymentFacts(paidAt != null, time(paidAt, now), order.refundDue());
    }

    private String time(Instant timeOrNull, Instant now) {
        if (timeOrNull == null) {
            return null;
        }
        var local = timeOrNull.atZone(timeZone);
        boolean today = local.toLocalDate().equals(now.atZone(timeZone).toLocalDate());
        return local.format(today ? TODAY : OTHER_DAY);
    }

    private static String amount(BigDecimal total) {
        return "INR " + total.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static double oneDecimal(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static String meaning(OrderStatus status, boolean riderAccepted) {
        return switch (status) {
            case PLACED -> "waiting for the payment";
            case ACCEPTED -> "paid, the kitchen is preparing the food";
            case READY ->
                    riderAccepted
                            ? "the food is ready and a rider is on the way to the restaurant"
                            : "the food is ready, no rider has accepted it yet";
            case PICKED_UP -> "the rider has the food and is on the way to the customer";
            case DELIVERED -> "the customer has the food";
            case CANCELLED -> "cancelled before it was picked up";
            case DELIVERY_FAILED -> "the rider could not deliver the food";
        };
    }

    private static String text(EndReason reason) {
        return switch (reason) {
            case CHANGED_MIND -> "the customer changed their mind";
            case CUSTOMER_UNREACHABLE -> "the customer could not be reached";
            case ITEM_UNAVAILABLE -> "an item was not available";
            case NO_RIDER_FOUND -> "no rider was found";
            case RIDER_PROBLEM -> "the rider had a problem";
            case NOT_PAID -> "the payment did not arrive in time";
            case OTHER, NOT_GIVEN -> "UNKNOWN, no reason was recorded";
        };
    }
}
