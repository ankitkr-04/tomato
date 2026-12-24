package com.indiaai.tomato.payments;

import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.orders.OrderStatus;

/** What a payment event means. The reasons are in SPEC-0006. */
final class PaymentRules {

    private PaymentRules() {}

    /** For an event that was not seen before. */
    static PaymentResult firstTime(OrderStatus order, boolean paidBefore) {
        if (paidBefore) {
            return PaymentResult.ALREADY_PAID;
        }
        return switch (order) {
            case PLACED -> PaymentResult.ACCEPTED;
            case CANCELLED -> PaymentResult.REFUND_DUE;
            case ACCEPTED, READY, PICKED_UP, DELIVERED, DELIVERY_FAILED ->
                    PaymentResult.ALREADY_PAID;
        };
    }

    /** A provider signs a repeat anew. The old signature comes from a recording. */
    static PaymentResult repeated(boolean sameOrder, boolean sameSignature) {
        if (!sameOrder) {
            throw new ApiException(ErrorCode.EVENT_ID_REUSED);
        }
        if (sameSignature) {
            throw new ApiException(ErrorCode.EVENT_REPLAYED);
        }
        return PaymentResult.DUPLICATE;
    }
}
