package com.indiaai.tomato.evaluation;

import com.indiaai.tomato.auth.RiderCapacity;
import com.indiaai.tomato.common.GeoPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Exists only when the hook is enabled, see {@link EvaluationConfig}. */
@RestController
@ConditionalOnBooleanProperty(EvaluationConfig.ENABLED)
class ActorController implements ActorApi {

    private static final int MAX_PER_ROLE = 1000;

    record ActorsRequest(
            @Min(0) @Max(MAX_PER_ROLE) Integer riders,
            @Min(0) @Max(MAX_PER_ROLE) Integer restaurants,
            @Min(0) @Max(MAX_PER_ROLE) Integer customers,
            @Valid GeoPoint near,
            @Min(RiderCapacity.MIN) @Max(RiderCapacity.MAX) Integer riderCapacity) {}

    record RiderActor(UUID id, String token, int capacity) {}

    record Actor(UUID id, String token) {}

    record ActorsResponse(
            List<RiderActor> riders, List<Actor> restaurants, List<Actor> customers) {}

    private final ActorService actors;

    ActorController(ActorService actors) {
        this.actors = actors;
    }

    @Override
    @PostMapping("/api/eval/actors")
    public ActorsResponse create(@Valid @RequestBody ActorsRequest request) {
        return actors.create(request);
    }
}
