package com.indiaai.tomato.orders;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("tomato.orders")
record OrderProperties(BigDecimal defaultTotal) {

    OrderProperties {
        if (defaultTotal == null || defaultTotal.signum() <= 0) {
            throw new IllegalArgumentException("tomato.orders.default-total must be positive");
        }
    }
}
