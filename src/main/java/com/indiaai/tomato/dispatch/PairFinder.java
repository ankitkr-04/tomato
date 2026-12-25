package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.orders.OrderAssignments;
import com.indiaai.tomato.orders.OrderAssignments.CollectedOrder;
import com.indiaai.tomato.orders.OrderAssignments.LockedOrder;
import com.indiaai.tomato.riders.RiderPlaces;
import com.indiaai.tomato.tracking.Arrivals;
import java.time.Duration;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Finds a rider who is already collecting at the same restaurant, for a second order on the same
 * route. Only while orders wait for want of riders. See SPEC-0010.
 */
@Component
class PairFinder {

    private static final Logger log = LoggerFactory.getLogger(PairFinder.class);

    record Pair(UUID riderId, UUID firstOrderId) {}

    private record Candidate(CollectedOrder first, Duration delay) {}

    private final OrderAssignments orders;
    private final SurgeReader surge;
    private final RiderPlaces places;
    private final Arrivals arrivals;
    private final DispatchProperties.Pairing settings;

    PairFinder(
            OrderAssignments orders,
            SurgeReader surge,
            RiderPlaces places,
            Arrivals arrivals,
            DispatchProperties properties) {
        this.orders = orders;
        this.surge = surge;
        this.places = places;
        this.arrivals = arrivals;
        this.settings = properties.pairing();
    }

    /** Takes a place of the rider whose second customer loses the least time. */
    Optional<Pair> reserve(LockedOrder order, double radiusKm, Collection<UUID> askedRiders) {
        if (!settings.enabled()) {
            return Optional.empty();
        }
        List<Candidate> fitting =
                orders.findCollected(order.restaurantId()).stream()
                        .filter(first -> !askedRiders.contains(first.riderId()))
                        .map(first -> new Candidate(first, delayWith(first, order)))
                        .filter(candidate -> candidate.delay().compareTo(settings.maxDelay()) <= 0)
                        .sorted(Comparator.comparing(Candidate::delay))
                        .toList();
        // Mostly nobody is collecting there, and then nothing else has to be read.
        if (fitting.isEmpty()
                || !surge.read()
                        .around(order.restaurant(), radiusKm)
                        .isAbove(settings.surgeAbove())) {
            return Optional.empty();
        }
        return places.reserveSecond(
                        fitting.stream().map(candidate -> candidate.first().riderId()).toList())
                .map(rider -> pairOf(rider, fitting));
    }

    private Duration delayWith(CollectedOrder first, LockedOrder order) {
        return arrivals.delayOfSecond(order.restaurant(), first.customer(), order.customer());
    }

    private static Pair pairOf(UUID riderId, List<Candidate> fitting) {
        Candidate chosen =
                fitting.stream()
                        .filter(candidate -> candidate.first().riderId().equals(riderId))
                        .findFirst()
                        .orElseThrow();
        log.debug(
                "Second order for rider {}, {} s later for one customer",
                riderId,
                chosen.delay().toSeconds());
        return new Pair(riderId, chosen.first().id());
    }
}
