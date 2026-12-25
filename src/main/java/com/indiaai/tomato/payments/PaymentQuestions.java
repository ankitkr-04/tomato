package com.indiaai.tomato.payments;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What support may read about payments. */
@Component
public class PaymentQuestions {

    private final PaymentRepository payments;

    PaymentQuestions(PaymentRepository payments) {
        this.payments = payments;
    }

    /** Empty while the order is not paid. */
    public Optional<Instant> paidAt(UUID orderId) {
        return payments.findPaidAt(orderId);
    }
}
