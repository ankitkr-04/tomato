package com.indiaai.tomato.riders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;

/** Documentation text for {@link RiderLocationController}. */
@Tag(name = "Riders")
interface RiderLocationApi {

    @Operation(
            summary = "Send the current position (rider only)",
            description =
                    """
                    Riders send this every 5 seconds, for their own ID only. A rider who is silent for 60 seconds counts as \
                    offline and gets no orders until the next ping.

                    The position may be sent as `lat` and `lng` or as `location`, which counts if both are there. \
                    `recorded_at` is optional: the time of the phone in ISO 8601 with an offset, such as \
                    `2026-12-24T19:00:00+05:30`. It puts buffered pings in order.

                    `result` in the answer is `STORED`, or `OUTDATED` when we already have a newer position; nothing \
                    changes then.\
                    """)
    @Refusals(ErrorCode.FORBIDDEN)
    RiderLocationController.Answer ping(
            Caller caller, UUID id, RiderLocationController.PingRequest request);
}
