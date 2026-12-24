package com.indiaai.tomato.riders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.GeoPoint;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class RiderLocationService {

    // Java accepts years that PostgreSQL cannot store.
    private static final int MAX_YEAR = 9999;

    private final LocationStore locations;

    RiderLocationService(LocationStore locations) {
        this.locations = locations;
    }

    PingResult ping(Caller caller, UUID riderId, GeoPoint position, String recordedAtOrNull) {
        if (!caller.id().equals(riderId)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        OffsetDateTime recordedAt = recordedAtOrNull == null ? null : parse(recordedAtOrNull);
        return locations.store(riderId, position, recordedAt)
                ? PingResult.STORED
                : PingResult.OUTDATED;
    }

    /** Not left to the JSON library: it would also take a bare number and guess its unit. */
    private static OffsetDateTime parse(String recordedAt) {
        try {
            OffsetDateTime time = OffsetDateTime.parse(recordedAt);
            if (Math.abs(time.getYear()) <= MAX_YEAR) {
                return time;
            }
        } catch (DateTimeParseException _) {
            // Refused below, with the same answer.
        }
        throw ApiException.invalidField(
                "recorded_at", "must be a time with an offset, such as 2026-12-24T19:00:00+05:30");
    }
}
