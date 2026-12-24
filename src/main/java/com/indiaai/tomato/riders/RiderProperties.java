package com.indiaai.tomato.riders;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("tomato.riders")
record RiderProperties(Duration onlineFor) {

    RiderProperties {
        if (onlineFor == null || !onlineFor.isPositive()) {
            throw new IllegalArgumentException("tomato.riders.online-for must be positive");
        }
    }
}
