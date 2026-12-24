package com.indiaai.tomato.payments;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController implements PaymentApi {

    record Answer(PaymentResult result) {}

    private static final byte[] NO_BODY = {};

    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    /** Neither part is required here: what is missing makes the signature wrong, not the format. */
    @Override
    @PostMapping("/api/payments/webhook")
    public Answer receive(
            @RequestHeader(name = WebhookSignature.HEADER, required = false) String signature,
            @RequestBody(required = false) byte[] body) {
        return new Answer(payments.receive(signature, body == null ? NO_BODY : body));
    }
}
