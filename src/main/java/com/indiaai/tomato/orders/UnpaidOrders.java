package com.indiaai.tomato.orders;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cancels orders that nobody has paid for too long. Otherwise a payment that arrives days later
 * would still start the kitchen. See ADR-0016.
 */
@Component
class UnpaidOrders {

    /** Keeps each transaction short, also after a long break with many old orders. */
    static final int BATCH = 100;

    private static final Logger log = LoggerFactory.getLogger(UnpaidOrders.class);

    private final OrderRepository orders;
    private final OrderProperties properties;

    UnpaidOrders(OrderRepository orders, OrderProperties properties) {
        this.orders = orders;
        this.properties = properties;
    }

    /** Dispatch is not told: it knows an order only from READY on. */
    @Scheduled(fixedDelayString = "${tomato.orders.unpaid-check-every}")
    void cancelOld() {
        if (properties.unpaidFor().isZero()) {
            return;
        }
        int cancelled;
        int total = 0;
        do {
            cancelled = orders.cancelUnpaid(properties.unpaidFor(), BATCH);
            total += cancelled;
        } while (cancelled == BATCH);
        if (total > 0) {
            log.info("Cancelled {} orders that were never paid", total);
        }
    }
}
