package com.indiaai.tomato.evaluation;

import com.indiaai.tomato.auth.AccountRepository;
import com.indiaai.tomato.auth.RiderCapacity;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.auth.TokenService;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.evaluation.ActorController.Actor;
import com.indiaai.tomato.evaluation.ActorController.ActorsRequest;
import com.indiaai.tomato.evaluation.ActorController.ActorsResponse;
import com.indiaai.tomato.evaluation.ActorController.RiderActor;
import com.indiaai.tomato.riders.LocationStore;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

class ActorService {

    private static final Logger log = LoggerFactory.getLogger(ActorService.class);

    private record Ids(List<UUID> riders, List<UUID> restaurants, List<UUID> customers) {}

    private final AccountRepository accounts;
    private final LocationStore locations;
    private final TokenService tokens;
    private final TransactionTemplate transaction;
    private final EvaluationProperties properties;

    ActorService(
            AccountRepository accounts,
            LocationStore locations,
            TokenService tokens,
            TransactionTemplate transaction,
            EvaluationProperties properties) {
        this.accounts = accounts;
        this.locations = locations;
        this.tokens = tokens;
        this.transaction = transaction;
        this.properties = properties;
    }

    ActorsResponse create(ActorsRequest request) {
        int capacity =
                request.riderCapacity() == null ? RiderCapacity.DEFAULT : request.riderCapacity();
        GeoPoint centre = request.near() == null ? properties.defaultCentre() : request.near();
        // The answer names no positions, so a test can only assume that its restaurant is at the
        // centre. Everybody else is scattered, or every ride would be 0 km long.
        List<GeoPoint> restaurants = Collections.nCopies(orZero(request.restaurants()), centre);
        List<GeoPoint> customers = scatter(request.customers(), centre);

        Ids ids =
                transaction.execute(_ -> {
                    List<UUID> riders = accounts.insertRiders(orZero(request.riders()), capacity);
                    locations.storeFirst(
                            riders.stream()
                                    .collect(
                                            Collectors.toMap(
                                                    Function.identity(),
                                                    _ -> randomPoint(centre))));
                    return new Ids(
                            riders,
                            accounts.insertRestaurants(restaurants),
                            accounts.insertCustomers(customers));
                });

        log.info(
                "Created {} riders, {} restaurants and {} customers for evaluation",
                ids.riders().size(),
                ids.restaurants().size(),
                ids.customers().size());
        return new ActorsResponse(
                ids.riders().stream()
                        .map(id -> new RiderActor(id, token(id, Role.RIDER), capacity))
                        .toList(),
                ids.restaurants().stream()
                        .map(id -> new Actor(id, token(id, Role.RESTAURANT)))
                        .toList(),
                ids.customers().stream()
                        .map(id -> new Actor(id, token(id, Role.CUSTOMER)))
                        .toList());
    }

    private List<GeoPoint> scatter(Integer count, GeoPoint centre) {
        return Stream.generate(() -> randomPoint(centre)).limit(orZero(count)).toList();
    }

    private GeoPoint randomPoint(GeoPoint centre) {
        return centre.randomNearby(properties.spreadKm(), ThreadLocalRandom.current());
    }

    private String token(UUID id, Role role) {
        return tokens.issue(id, role).value();
    }

    private static int orZero(Integer count) {
        return count == null ? 0 : count;
    }
}
