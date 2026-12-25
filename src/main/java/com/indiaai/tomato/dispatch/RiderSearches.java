package com.indiaai.tomato.dispatch;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What support may read about the search for a rider. */
@Component
public class RiderSearches {

    /** {@code passed} counts the riders who let their offer expire. */
    public record RiderSearch(int asked, int passed) {}

    private final OfferRepository offers;

    RiderSearches(OfferRepository offers) {
        this.offers = offers;
    }

    /** When a rider accepted. Orders without such a rider are missing in the answer. */
    public Map<UUID, Instant> acceptedAt(Collection<UUID> orderIds) {
        return offers.findAcceptedAt(orderIds);
    }

    public RiderSearch of(UUID orderId) {
        return offers.countAsked(orderId);
    }
}
