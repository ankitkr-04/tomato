package com.indiaai.tomato.riders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.GeoPoint;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RiderLocationController implements RiderLocationApi {

    record PingRequest(
            @Valid GeoPoint location,
            Double lat,
            Double lng,
            @Schema(format = "date-time") String recordedAt) {

        /** One place to look for the position, and one validation, however the client sent it. */
        PingRequest {
            if (location == null) {
                location = new GeoPoint(lat, lng);
            }
        }
    }

    record Answer(PingResult result) {}

    private final RiderLocationService locations;

    RiderLocationController(RiderLocationService locations) {
        this.locations = locations;
    }

    @Override
    @PostMapping("/api/riders/{id}/location")
    public Answer ping(
            @AuthenticationPrincipal Caller caller,
            @PathVariable UUID id,
            @Valid @RequestBody PingRequest request) {
        return new Answer(locations.ping(caller, id, request.location(), request.recordedAt()));
    }
}
