package com.indiaai.tomato.orders;

import com.indiaai.tomato.common.OpenTransaction;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What a payment may do to an order. The caller opens the transaction, so that the payment and the
 * order change together, and locks the order first.
 */
@Component
public class OrderPayments {

    public record LockedOrder(OrderStatus status, BigDecimal total) {}

    private final OrderRepository orders;

    OrderPayments(OrderRepository orders) {
        this.orders = orders;
    }

    /** Nobody else can change the order until the transaction ends. */
    public Optional<LockedOrder> lock(UUID id) {
        OpenTransaction.require();
        return orders.lock(id).map(order -> new LockedOrder(order.status(), order.total()));
    }

    public void accept(UUID id) {
        OpenTransaction.require();
        orders.updateStatus(id, OrderStatus.PLACED, OrderStatus.ACCEPTED, null, false);
        orders.insertEvent(id, OrderStatus.PLACED, OrderStatus.ACCEPTED, null);
    }

    /** For an order that was cancelled before its payment arrived. It stays cancelled. */
    public void markRefundDue(UUID id) {
        OpenTransaction.require();
        orders.markRefundDue(id);
    }
}
