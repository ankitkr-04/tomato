package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.dispatch.JobRepository.Job;
import com.indiaai.tomato.dispatch.OfferRepository.AskedRider;
import com.indiaai.tomato.dispatch.OfferRepository.LiveOffer;
import com.indiaai.tomato.orders.OrderAssignments;
import com.indiaai.tomato.orders.OrderAssignments.LockedOrder;
import com.indiaai.tomato.riders.RiderPlaces;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds a rider for one order at a time. Each step is one short transaction that locks the job, the
 * order, the offer and the rider, always in this order. See SPEC-0004 and DOM-0003.
 */
@Service
@EnableConfigurationProperties(DispatchProperties.class)
class Dispatcher {

    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);

    private static final int METRES_PER_KM = 1000;

    /** Carries the order out of a transaction that is rolled back. */
    private static final class StepFailed extends RuntimeException {

        private final UUID orderId;

        StepFailed(UUID orderId, RuntimeException cause) {
            super(cause);
            this.orderId = orderId;
        }
    }

    private final JobRepository jobs;
    private final OfferRepository offers;
    private final OrderAssignments orders;
    private final RiderPlaces places;
    private final DispatchProperties properties;
    private final TransactionTemplate transaction;
    private final OverdueWarning overdue = new OverdueWarning();

    Dispatcher(
            JobRepository jobs,
            OfferRepository offers,
            OrderAssignments orders,
            RiderPlaces places,
            DispatchProperties properties,
            TransactionTemplate transaction) {
        this.jobs = jobs;
        this.offers = offers;
        this.orders = orders;
        this.places = places;
        this.properties = properties;
        this.transaction = transaction;
    }

    /** Takes the next step for one order that is due. False when none is. */
    boolean runNextStep() {
        try {
            return transaction.execute(_ -> {
                Optional<Job> job = jobs.claim();
                job.ifPresent(this::handle);
                return job.isPresent();
            });
        } catch (StepFailed failure) {
            log.error("Dispatch of order {} failed", failure.orderId, failure.getCause());
            // Otherwise this job would be the first one again and block all others.
            jobs.pause(failure.orderId, properties.pauseAfterError());
            return true;
        }
    }

    private void handle(Job job) {
        overdue.check(job.secondsOverdue());
        try {
            LockedOrder order = orders.lock(job.orderId());
            if (!order.needsRider()) {
                jobs.delete(job.orderId());
                return;
            }
            Optional<LiveOffer> offer = offers.lockLive(job.orderId());
            if (offer.isPresent()) {
                endOffer(job, offer.get());
            } else {
                makeOffer(job, order);
            }
        } catch (RuntimeException exception) {
            throw new StepFailed(job.orderId(), exception);
        }
    }

    /** The next rider is asked in the next step, so that no transaction holds two riders. */
    private void endOffer(Job job, LiveOffer offer) {
        // The offer has ended when it returns true, so the job stays due.
        if (offers.expire(offer.id())) {
            places.release(offer.riderId());
        }
        jobs.sleepUntil(job.orderId(), offer.expiresAt());
    }

    private void makeOffer(Job job, LockedOrder order) {
        double radiusKm =
                job.secondsReady() >= seconds(properties.widenAfter())
                        ? properties.wideRadiusKm()
                        : properties.radiusKm();
        Optional<UUID> rider = reserve(job.orderId(), order, radiusKm * METRES_PER_KM);
        if (rider.isEmpty()) {
            jobs.retryIn(job.orderId(), properties.retry().delayAfter(job.tries()));
            return;
        }
        OffsetDateTime end = offers.insert(job.orderId(), rider.get(), properties.offerValidFor());
        jobs.sleepUntil(job.orderId(), end);
        log.debug("Offered order {} to rider {}", job.orderId(), rider.get());
    }

    /** Riders who let an offer for this order pass come last, and only after a while. */
    private Optional<UUID> reserve(UUID orderId, LockedOrder order, double radiusMetres) {
        List<AskedRider> asked = offers.findAsked(orderId);
        List<UUID> all = asked.stream().map(AskedRider::riderId).toList();
        List<UUID> askedJustNow =
                asked.stream()
                        .filter(rider -> rider.secondsAgo() < seconds(properties.askAgainAfter()))
                        .map(AskedRider::riderId)
                        .toList();
        Optional<UUID> rider = places.reserveNearest(order.restaurant(), radiusMetres, all);
        if (rider.isPresent() || askedJustNow.size() == all.size()) {
            return rider;
        }
        return places.reserveNearest(order.restaurant(), radiusMetres, askedJustNow);
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }
}
