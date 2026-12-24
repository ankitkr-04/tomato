package com.indiaai.tomato.tracking;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Documentation text for {@link TrackingController}. */
@Tag(name = "Tracking")
interface TrackingApi {

    @Operation(
            summary = "Follow an order live (server-sent events)",
            description =
                    """
                    For the customer and the restaurant of the order, and admins. The connection stays open. The first \
                    event has the present state; every event has all fields, so only the newest one matters.

                    `status`: the first event, and every change of the status. `location`: a new position of the rider or \
                    another arrival time. A comment every 15 seconds keeps the connection open.

                    `rider_location` is null until a rider has accepted. `eta` is null until the order is paid; \
                    `uncertain` says that it is only a rough guess. The server closes the stream after `DELIVERED`, \
                    `CANCELLED` or `DELIVERY_FAILED`, and after 2 hours at the latest. Then connect again if the order is \
                    not finished.

                    This page waits for the end of an answer. Use `curl -N` to see the events as they come.\
                    """)
    @ApiResponse(
            responseCode = "200",
            description = "The stream",
            content =
                    @Content(
                            mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
                            schema = @Schema(implementation = TrackingState.class)))
    @Refusals({ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND, ErrorCode.TOO_MANY_STREAMS})
    ResponseEntity<SseEmitter> track(Caller caller, UUID id);
}
