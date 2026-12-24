package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;

/** Documentation text for {@link OfferController}. */
@Tag(name = "Offers")
interface OfferApi {

    @Operation(
            summary = "List the open offers of a rider",
            description =
                    """
                    Orders that are offered to this rider at the moment, oldest first. Riders ask for their own ID, admins \
                    for any. An offer appears within about a second after the food is ready and disappears after 30 seconds.\
                    """)
    @Refusals(ErrorCode.FORBIDDEN)
    OfferController.OffersResponse list(Caller caller, UUID id);

    @Operation(
            summary = "Accept an offer (rider only)",
            description =
                    """
                    The order then belongs to this rider and stays `READY` until pickup. Repeating a successful request \
                    gives the same answer. No body is needed.

                    409 `OFFER_EXPIRED` after 30 seconds, 409 `OFFER_UNAVAILABLE` when the offer ended for another \
                    reason, such as a cancelled order. An offer to another rider gives 404. An admin cannot accept for a \
                    rider.\
                    """)
    @Refusals({
        ErrorCode.FORBIDDEN,
        ErrorCode.NOT_FOUND,
        ErrorCode.OFFER_EXPIRED,
        ErrorCode.OFFER_UNAVAILABLE
    })
    OfferController.AcceptResponse accept(Caller caller, UUID id, UUID offerId);
}
