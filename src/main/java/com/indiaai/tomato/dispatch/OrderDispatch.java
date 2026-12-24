package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.common.OpenTransaction;
import com.indiaai.tomato.orders.OrderFollowUp;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.riders.RiderPlaces;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Starts dispatch when the food is ready, and gives the rider's place back when an order ends. */
@Component
class OrderDispatch implements OrderFollowUp {

    private final JobRepository jobs;
    private final OfferRepository offers;
    private final RiderPlaces places;

    OrderDispatch(JobRepository jobs, OfferRepository offers, RiderPlaces places) {
        this.jobs = jobs;
        this.offers = offers;
        this.places = places;
    }

    @Override
    public void statusChanged(UUID orderId, OrderStatus to) {
        OpenTransaction.require();
        switch (to) {
            case READY -> jobs.insert(orderId);
            // The job stays, because it would have to be locked before the order. The worker
            // removes it when it is due and finds an order that needs no rider.
            case CANCELLED ->
                    offers.lockLive(orderId)
                            .ifPresent(offer -> {
                                offers.cancel(offer.id());
                                places.release(offer.riderId());
                            });
            case DELIVERED, DELIVERY_FAILED ->
                    offers.lockLive(orderId).ifPresent(offer -> places.release(offer.riderId()));
            case PLACED, ACCEPTED, PICKED_UP -> {
                // Nothing to do for dispatch.
            }
        }
    }
}
