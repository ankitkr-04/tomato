package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.dispatch.OfferRepository.PairCount;
import com.indiaai.tomato.dispatch.SurgeService.RestaurantState;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SurgeController implements SurgeApi {

    record SurgeState(
            boolean pairingEnabled,
            int waitingOrders,
            int freeRiders,
            List<RestaurantState> restaurants,
            PairCount pairsLastHour) {}

    private final SurgeService surge;

    SurgeController(SurgeService surge) {
        this.surge = surge;
    }

    @Override
    @GetMapping("/api/dispatch/surge")
    public SurgeState show() {
        return surge.read();
    }
}
