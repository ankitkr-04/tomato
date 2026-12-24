package com.indiaai.tomato.payments;

/** The answer to a genuine event. See SPEC-0006. */
enum PaymentResult {
    ACCEPTED,
    REFUND_DUE,
    ALREADY_PAID,
    DUPLICATE,
    IGNORED
}
