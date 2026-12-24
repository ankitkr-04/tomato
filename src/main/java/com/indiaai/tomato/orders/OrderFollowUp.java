package com.indiaai.tomato.orders;

import java.util.UUID;

/**
 * What else must happen when a caller changes the status of an order. Declared here and implemented
 * by the dispatch module, so that orders do not depend on it.
 */
public interface OrderFollowUp {

    /** Runs in the transaction of the change, with the order locked. A failure undoes both. */
    void statusChanged(UUID orderId, OrderStatus to);
}
