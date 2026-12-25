package com.indiaai.tomato.support;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.orders.OrderStatus;
import java.util.List;

/**
 * Everything an answer may be built from. The model gets exactly this, and so does the caller. It
 * therefore holds no names, IDs or positions. Times are texts such as "19:42", or "24 Dec 19:42"
 * when it is not today.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Facts(
        Role askedBy,
        String now,
        OrderFacts order,
        ArrivalFacts arrival,
        DelayFacts delay,
        PaymentFacts payment,
        RiderSearchFacts riderSearch,
        List<RecentOrderFacts> recentOrders) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OrderFacts(
            OrderStatus status,
            String meaning,
            String since,
            String placedAt,
            String acceptedAt,
            String readyAt,
            String pickedUpAt,
            String deliveredAt,
            String endedBecause,
            String total,
            boolean callerMayCancel,
            int otherUnfinishedOrders) {}

    /** {@code note} says why nothing is known, because models like to fill a silent gap. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ArrivalFacts(
            boolean known,
            String note,
            Long minutesLeft,
            String clockTime,
            Boolean uncertain,
            Boolean riderAccepted,
            Double riderDistanceKm,
            Long riderPositionAgeMinutes) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DelayFacts(
            boolean late,
            Long minutesLate,
            String promisedAt,
            DelayReason reason,
            String reasonText,
            DelayRule.MinutesOver minutesOver) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PaymentFacts(boolean paid, String paidAt, boolean refundDue) {}

    record RiderSearchFacts(int ridersAsked, int ridersWhoLetItPass, boolean riderAccepted) {}

    record RecentOrderFacts(OrderStatus status, String placedAt, String total) {}

    Facts with(RiderSearchFacts search) {
        return new Facts(askedBy, now, order, arrival, delay, payment, search, recentOrders);
    }

    Facts with(List<RecentOrderFacts> recent) {
        return new Facts(askedBy, now, order, arrival, delay, payment, riderSearch, recent);
    }
}
