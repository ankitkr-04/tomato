package com.indiaai.tomato.payments;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** Checked while the application starts: with an empty secret, everyone could sign payments. */
@ConfigurationProperties("tomato.payments")
record PaymentProperties(String webhookSecret) {

    PaymentProperties {
        if (!StringUtils.hasText(webhookSecret)) {
            throw new IllegalArgumentException("TOMATO_PAYMENT_WEBHOOK_SECRET must be set");
        }
    }

    /** The generated text would contain the secret. */
    @Override
    public String toString() {
        return "PaymentProperties[]";
    }
}
