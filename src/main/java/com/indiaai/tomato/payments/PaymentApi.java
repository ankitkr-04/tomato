package com.indiaai.tomato.payments;

import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Documentation text for {@link PaymentController}. */
@Tag(name = "Payments")
interface PaymentApi {

    @Operation(
            summary = "Receive a payment event (signed by the provider)",
            description =
                    """
                    No token: the header `X-Signature: t=<unix seconds>,v1=<hex>` proves the sender. `v1` is the \
                    HMAC-SHA256 of `<t>.<raw body>` with the shared secret, and `t` may be at most 300 seconds away from \
                    now. Otherwise the answer is 401 `INVALID_SIGNATURE`.

                    `payment.succeeded` accepts a PLACED order. `result` in the answer is `ACCEPTED`, `REFUND_DUE` (the \
                    order was cancelled before), `ALREADY_PAID`, `DUPLICATE` (the provider repeated the event with a new \
                    signature) or `IGNORED` (another type of event).

                    Refused without effect: a copy of an earlier request (409 `EVENT_REPLAYED`), an event ID that belongs \
                    to another order (409 `EVENT_ID_REUSED`), an unknown order (404), and an amount that is not the total \
                    of the order (422 `AMOUNT_MISMATCH`).\
                    """)
    @Refusals({
        ErrorCode.INVALID_SIGNATURE,
        ErrorCode.NOT_FOUND,
        ErrorCode.EVENT_REPLAYED,
        ErrorCode.EVENT_ID_REUSED,
        ErrorCode.AMOUNT_MISMATCH
    })
    PaymentController.Answer receive(
            @Parameter(required = true) String signature,
            @RequestBody(
                            required = true,
                            content =
                                    @Content(
                                            mediaType = "application/json",
                                            schema = @Schema(type = "object"),
                                            examples =
                                                    @ExampleObject(
                                                            """
                                                            {"id": "evt_1", "type": "payment.succeeded", "data": \
                                                            {"order_id": "019b4f0e-5a3c-7d10-8f52-1c2d3e4f5a6b", "amount": 100.00}}\
                                                            """)))
                    byte[] body);
}
