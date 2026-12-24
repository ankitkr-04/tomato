package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.dispatch.OfferRepository.OpenOffer;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OfferController implements OfferApi {

    record OffersResponse(List<OpenOffer> offers) {}

    record AcceptResponse(OfferStatus result, UUID offerId, UUID orderId) {}

    private final OfferService offers;

    OfferController(OfferService offers) {
        this.offers = offers;
    }

    @Override
    @GetMapping("/api/riders/{id}/offers")
    public OffersResponse list(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return new OffersResponse(offers.findOpen(caller, id));
    }

    @Override
    @PostMapping("/api/riders/{id}/offers/{offerId}/accept")
    public AcceptResponse accept(
            @AuthenticationPrincipal Caller caller,
            @PathVariable UUID id,
            @PathVariable UUID offerId) {
        return new AcceptResponse(
                OfferStatus.ACCEPTED, offerId, offers.accept(caller, id, offerId));
    }
}
