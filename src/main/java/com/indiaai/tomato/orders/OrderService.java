package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.common.SqlState;
import com.indiaai.tomato.orders.OrderRepository.Insertion;
import com.indiaai.tomato.orders.OrderRepository.NewOrder;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
@EnableConfigurationProperties(OrderProperties.class)
class OrderService {

    private static final Pattern VISIBLE_ASCII = Pattern.compile("[!-~]{1,200}");

    record Placement(Order order, boolean created) {}

    private final OrderRepository orders;
    private final OrderProperties properties;
    private final TransactionTemplate transaction;
    private final JsonMapper jsonMapper;

    OrderService(
            OrderRepository orders,
            OrderProperties properties,
            TransactionTemplate transaction,
            JsonMapper jsonMapper) {
        this.orders = orders;
        this.properties = properties;
        this.transaction = transaction;
        this.jsonMapper = jsonMapper;
    }

    Placement place(Caller customer, String idempotencyKey, CreateOrderRequest request) {
        NewOrder order = checked(customer, idempotencyKey, request);
        try {
            return transaction.execute(_ -> {
                Insertion insertion = orders.insertOrFind(order);
                if (insertion.created()) {
                    orders.insertEvent(
                            insertion.order().id(), null, OrderStatus.PLACED, customer.id());
                } else if (!insertion.sameRequest()) {
                    throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
                }
                return new Placement(insertion.order(), insertion.created());
            });
        } catch (DataAccessException exception) {
            // Valid JSON that jsonb cannot hold: a null character, or a number beyond its range.
            if (SqlState.isInvalidData(exception)) {
                throw new ApiException(ErrorCode.MALFORMED_REQUEST);
            }
            throw exception;
        }
    }

    Order find(Caller caller, UUID id) {
        return orders.findVisible(id, caller)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** The order is locked before the decision, so no other change can make the decision wrong. */
    Order changeStatus(Caller caller, UUID id, OrderStatus to, String reasonText) {
        return transaction.execute(_ -> {
            Order order =
                    orders.lockVisible(id, caller)
                            .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            if (order.status() == to) {
                if (!OrderTransitions.mayRepeat(caller.role(), to)) {
                    throw new ApiException(ErrorCode.FORBIDDEN);
                }
                return order;
            }
            checkAllowed(caller, order, to);
            EndReason reason = to.endsEarly() ? EndReason.from(reasonText) : null;
            boolean refundDue =
                    to.endsEarly()
                            && CancellationRules.refundDue(order.status(), caller.role(), reason);
            Order changed = orders.updateStatus(id, order.status(), to, reason, refundDue);
            orders.insertEvent(id, order.status(), to, caller.id());
            return changed;
        });
    }

    /**
     * Accepts a paid order. False when it is no longer PLACED. Joins the transaction of the caller,
     * so that the payment and the order change together.
     */
    boolean acceptPaid(UUID id) {
        return transaction.execute(_ -> {
            Order order = orders.lock(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            if (order.status() != OrderStatus.PLACED) {
                return false;
            }
            orders.updateStatus(id, OrderStatus.PLACED, OrderStatus.ACCEPTED, null, false);
            orders.insertEvent(id, OrderStatus.PLACED, OrderStatus.ACCEPTED, null);
            return true;
        });
    }

    /** Whether the change is possible comes before who asks, see SPEC-0002. */
    private static void checkAllowed(Caller caller, Order order, OrderStatus to) {
        if (!OrderTransitions.isLegal(order.status(), to)
                || (to.needsRider() && order.riderId() == null)) {
            throw new ApiException(ErrorCode.ILLEGAL_TRANSITION);
        }
        if (to == OrderStatus.ACCEPTED) {
            throw new ApiException(ErrorCode.ORDER_NOT_PAID);
        }
        if (!OrderTransitions.mayChange(caller.role(), order.status(), to)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
    }

    private NewOrder checked(Caller customer, String idempotencyKey, CreateOrderRequest request) {
        if (idempotencyKey == null || !VISIBLE_ASCII.matcher(idempotencyKey).matches()) {
            throw ApiException.invalidField(
                    OrderController.IDEMPOTENCY_KEY,
                    "this header is required, with 1 to 200 visible ASCII characters");
        }
        if (!orders.restaurantExists(request.restaurantId())) {
            throw ApiException.invalidField("restaurant_id", "is not a known restaurant");
        }
        GeoPoint location = request.location();
        if (location == null) {
            location =
                    orders.customerPosition(customer.id())
                            .orElseThrow(() ->
                                    ApiException.invalidField(
                                            "location",
                                            "is required, because the customer has no stored position"));
        }
        return new NewOrder(
                customer.id(),
                request.restaurantId(),
                request.total() == null ? properties.defaultTotal() : request.total(),
                location,
                idempotencyKey,
                jsonMapper.writeValueAsString(request));
    }
}
