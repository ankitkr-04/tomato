package com.indiaai.tomato.orders;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.indiaai.tomato.common.GeoPoint;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Written back to JSON as a whole, unknown fields included, to compare repeated requests. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record CreateOrderRequest(
        @NotNull UUID restaurantId,
        @DecimalMin(value = "0", inclusive = false)
                @DecimalMax("100000")
                @Digits(integer = 6, fraction = 2)
                BigDecimal total,
        @Valid GeoPoint location,
        Double lat,
        Double lng,
        @Hidden @JsonAnySetter @JsonAnyGetter Map<String, JsonNode> otherFields) {

    /** One place to look for the position, and one validation, however the client sent it. */
    CreateOrderRequest {
        if (location == null && (lat != null || lng != null)) {
            location = new GeoPoint(lat, lng);
        }
    }
}
