package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Caller;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What support may read about orders. It changes nothing. */
@Component
public class OrderQuestions {

    public record OrderDetails(
            UUID id,
            UUID customerId,
            OrderStatus status,
            BigDecimal total,
            Instant createdAt,
            EndReason endReasonOrNull,
            boolean refundDue,
            boolean callerMayCancel) {}

    public record RecentOrder(OrderStatus status, BigDecimal total, Instant createdAt) {}

    private final OrderRepository orders;

    OrderQuestions(OrderRepository orders) {
        this.orders = orders;
    }

    /** Empty also when the order exists, but this caller may not see it. */
    public Optional<OrderDetails> find(Caller caller, UUID id) {
        return orders.findVisible(id, caller)
                .map(order ->
                        new OrderDetails(
                                order.id(),
                                order.customerId(),
                                order.status(),
                                order.total(),
                                order.createdAt(),
                                order.reason(),
                                order.refundDue(),
                                CancellationRules.mayCancel(order.status())
                                        .contains(caller.role())));
    }

    /** The order that a customer most likely means: the newest unfinished one, else the newest. */
    public Optional<UUID> newestOf(UUID customerId) {
        return orders.findNewest(customerId);
    }

    public int otherUnfinished(UUID customerId, UUID exceptId) {
        return orders.countOtherUnfinished(customerId, exceptId);
    }

    /** Newest first. */
    public List<RecentOrder> recentOf(UUID customerId, int limit) {
        return orders.findRecent(customerId, limit);
    }

    /** Oldest first. */
    public List<UUID> unfinished(int limit) {
        return orders.findUnfinished(limit);
    }
}
