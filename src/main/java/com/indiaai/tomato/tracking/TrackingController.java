package com.indiaai.tomato.tracking;

import com.indiaai.tomato.auth.Caller;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class TrackingController implements TrackingApi {

    private final TrackingService tracking;

    TrackingController(TrackingService tracking) {
        this.tracking = tracking;
    }

    @Override
    @GetMapping("/api/orders/{id}/track")
    public ResponseEntity<SseEmitter> track(
            @AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        // Both headers keep proxies from holding events back: no compression, no buffering.
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(tracking.open(caller, id));
    }
}
