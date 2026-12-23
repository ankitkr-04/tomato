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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

class ActorService {

    private static final Logger log = LoggerFactory.getLogger(ActorService.class);

    private record Ids(List<UUID> riders, List<UUID> restaurants, List<UUID> customers) {}

    private final AccountRepository accounts;
    private final TokenService tokens;
    private final TransactionTemplate transaction;
    private final EvaluationProperties properties;

    ActorService(
            AccountRepository accounts,
            TokenService tokens,
            TransactionTemplate transaction,
            EvaluationProperties properties) {
        this.accounts = accounts;
        this.tokens = tokens;
        this.transaction = transaction;
        this.properties = properties;
    }

    ActorsResponse create(ActorsRequest request) {
        int capacity =
                request.riderCapacity() == null ? RiderCapacity.DEFAULT : request.riderCapacity();
        GeoPoint centre = request.near() == null ? properties.defaultCentre() : request.near();
        List<GeoPoint> restaurants = scatter(request.restaurants(), centre);
        List<GeoPoint> customers = scatter(request.customers(), centre);

        Ids ids =
                transaction.execute(status ->
                        new Ids(
                                accounts.insertRiders(orZero(request.riders()), capacity),
                                accounts.insertRestaurants(restaurants),
                                accounts.insertCustomers(customers)));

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
        return Stream.generate(() ->
                        centre.randomNearby(properties.spreadKm(), ThreadLocalRandom.current()))
                .limit(orZero(count))
                .toList();
    }

    private String token(UUID id, Role role) {
        return tokens.issue(id, role).value();
    }

    private static int orZero(Integer count) {
        return count == null ? 0 : count;
    }
}
