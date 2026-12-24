package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.dispatch.OfferRepository.OpenOffer;
import com.indiaai.tomato.orders.OrderAssignments;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class OfferService {

    private final OfferRepository offers;
    private final OrderAssignments orders;
    private final TransactionTemplate transaction;

    OfferService(OfferRepository offers, OrderAssignments orders, TransactionTemplate transaction) {
        this.offers = offers;
        this.orders = orders;
        this.transaction = transaction;
    }

    List<OpenOffer> findOpen(Caller caller, UUID riderId) {
        if (caller.role() != Role.ADMIN && !caller.id().equals(riderId)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return offers.findOpen(riderId);
    }

    /**
     * Returns the order. Locks it before the offer, as cancelling and dispatching do. Accepting
     * takes no place, because the offer has reserved one already.
     */
    UUID accept(Caller caller, UUID riderId, UUID offerId) {
        if (!caller.id().equals(riderId)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return transaction.execute(_ -> {
            UUID orderId =
                    offers.findOrder(offerId, riderId)
                            .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            orders.lock(orderId);
            OfferStatus before = offers.lock(offerId);
            if (offers.accept(offerId)) {
                orders.assign(orderId, riderId);
            } else {
                requireAccepted(before);
            }
            return orderId;
        });
    }

    /** A rider who repeats a successful accept gets the same answer again. */
    private static void requireAccepted(OfferStatus status) {
        switch (status) {
            case ACCEPTED -> {
                // Nothing left to do.
            }
            // Still PENDING means that the time is over and no worker has noticed yet.
            case PENDING, EXPIRED -> throw new ApiException(ErrorCode.OFFER_EXPIRED);
            case CANCELLED -> throw new ApiException(ErrorCode.OFFER_UNAVAILABLE);
        }
    }
}
