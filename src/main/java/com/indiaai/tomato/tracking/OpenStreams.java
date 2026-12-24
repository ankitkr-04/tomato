package com.indiaai.tomato.tracking;

import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** All streams of this process, and how many there may be. */
@Component
class OpenStreams {

    private final TrackingProperties settings;
    private final Set<TrackingStream> streams = new HashSet<>();
    private boolean stopping;

    OpenStreams(TrackingProperties settings) {
        this.settings = settings;
    }

    /** Counts and adds in one step, so parallel requests cannot pass the limits together. */
    synchronized void add(TrackingStream stream) {
        if (stopping || streams.size() >= settings.maxStreams()) {
            throw new ApiException(ErrorCode.BUSY);
        }
        long ofThisUser =
                streams.stream().filter(open -> open.userId().equals(stream.userId())).count();
        if (ofThisUser >= settings.maxStreamsPerUser()) {
            throw new ApiException(ErrorCode.TOO_MANY_STREAMS);
        }
        streams.add(stream);
    }

    synchronized void remove(TrackingStream stream) {
        streams.remove(stream);
    }

    synchronized List<TrackingStream> all() {
        return List.copyOf(streams);
    }

    synchronized void acceptNew() {
        stopping = false;
    }

    /** Refuses new streams and ends the open ones, without waiting for them. */
    synchronized void closeAll() {
        stopping = true;
        Instant now = Instant.now();
        all().forEach(stream -> stream.close(now));
    }
}
