package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.orders.OrderAssignments;
import com.indiaai.tomato.riders.RiderPlaces;
import org.springframework.stereotype.Component;

/** Reads the whole city in three short queries: a surge is when few riders are free. */
@Component
class SurgeReader {

    private final JobRepository jobs;
    private final OrderAssignments orders;
    private final RiderPlaces places;

    SurgeReader(JobRepository jobs, OrderAssignments orders, RiderPlaces places) {
        this.jobs = jobs;
        this.orders = orders;
        this.places = places;
    }

    Surge read() {
        return new Surge(orders.countWaiting(jobs.findWithoutOffer()), places.findFreeRiders());
    }
}
