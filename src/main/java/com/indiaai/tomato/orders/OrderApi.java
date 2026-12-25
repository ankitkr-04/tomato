package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.ResponseEntity;

/** Documentation text for {@link OrderController}. */
@Tag(name = "Orders")
interface OrderApi {

    @Operation(
            summary = "Place an order (customer only)",
            description =
                    """
                    The header `Idempotency-Key` is required: 1 to 200 visible ASCII characters, new for each intended \
                    order. Repeating a request with the same key and body returns the existing order with 200 instead of \
                    201. The same key with another body gives 422 `IDEMPOTENCY_KEY_REUSED`.

                    Only `restaurant_id` is required. `total` defaults to 100.00. The position defaults to the one stored \
                    for the customer and may be sent as `location` or as `lat` and `lng`. Other fields are kept, but not \
                    interpreted.\
                    """)
    @ApiResponse(responseCode = "201", description = "A new order", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "200",
            description = "The existing order, for a repeated request",
            useReturnTypeSchema = true)
    @Refusals({ErrorCode.FORBIDDEN, ErrorCode.IDEMPOTENCY_KEY_REUSED})
    ResponseEntity<Order> create(
            Caller caller,
            @Parameter(required = true) String idempotencyKey,
            CreateOrderRequest request);

    @Operation(
            summary = "Read an order",
            description =
                    "For its customer, its restaurant, its rider and admins, and for a rider while the order is offered to"
                            + " them. Everyone else gets 404.")
    @Refusals(ErrorCode.NOT_FOUND)
    Order get(Caller caller, UUID id);

    @Operation(
            summary = "Change the status of an order",
            description =
                    """
                    Restaurant: `READY`, which starts the search for a rider. Assigned rider: `PICKED_UP`, `DELIVERED`, `DELIVERY_FAILED`. Customer and \
                    restaurant: `CANCELLED` until the food is ready. Admin: all of these, and `CANCELLED` until pickup. \
                    `ACCEPTED` is set only by a payment.

                    `CANCELLED` and `DELIVERY_FAILED` may add a `reason`: `CHANGED_MIND`, `ITEM_UNAVAILABLE`, \
                    `NO_RIDER_FOUND`, `CUSTOMER_UNREACHABLE`, `RIDER_PROBLEM` or `OTHER`. `refund_due` in the answer says \
                    whether the customer gets the money back. An order that is not paid in time, by default within an hour, is cancelled by the \
                    system, with the reason `NOT_PAID`.

                    Asking for the current status again changes nothing and gives 200. An impossible change gives 409 \
                    `ILLEGAL_TRANSITION`, accepting an unpaid order 409 `ORDER_NOT_PAID`. If the order is locked for \
                    more than 3 seconds, the answer is 503 with `Retry-After`.\
                    """)
    @Refusals({
        ErrorCode.FORBIDDEN,
        ErrorCode.NOT_FOUND,
        ErrorCode.ILLEGAL_TRANSITION,
        ErrorCode.ORDER_NOT_PAID
    })
    Order changeStatus(Caller caller, UUID id, OrderController.ChangeStatusRequest request);
}
