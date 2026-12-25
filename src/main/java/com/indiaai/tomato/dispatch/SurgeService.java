package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.dispatch.SurgeController.SurgeState;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Shows an admin what the workers decide with. */
@Service
class SurgeService {

    private static final int MAX_RESTAURANTS = 50;

    record RestaurantState(UUID restaurantId, int waitingOrders, int freeRiders, boolean surge) {}

    private final SurgeReader reader;
    private final OfferRepository offers;
    private final DispatchProperties properties;

    SurgeService(SurgeReader reader, OfferRepository offers, DispatchProperties properties) {
        this.reader = reader;
        this.offers = offers;
        this.properties = properties;
    }

    SurgeState read() {
        Surge city = reader.read();
        return new SurgeState(
                properties.pairing().enabled(),
                city.waitingOrders(),
                city.freeRiders().size(),
                city.waiting().stream()
                        .limit(MAX_RESTAURANTS)
                        .map(restaurant -> {
                            Surge around =
                                    city.around(restaurant.position(), properties.radiusKm());
                            return new RestaurantState(
                                    restaurant.id(),
                                    restaurant.orders(),
                                    around.freeRiders().size(),
                                    around.isAbove(properties.pairing().surgeAbove()));
                        })
                        .toList(),
                offers.countPairsOfLastHour());
    }
}
