package com.indiaai.tomato.evaluation;

import com.indiaai.tomato.common.GeoPoint;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("tomato.evaluation")
record EvaluationProperties(
        boolean enabled, double defaultLat, double defaultLng, double spreadKm) {

    GeoPoint defaultCentre() {
        return new GeoPoint(defaultLat, defaultLng);
    }
}
