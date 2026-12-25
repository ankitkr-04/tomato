package com.indiaai.tomato.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.evaluation.ActorController.Actor;
import com.indiaai.tomato.evaluation.ActorController.ActorsResponse;
import com.indiaai.tomato.evaluation.ActorController.RiderActor;
import com.indiaai.tomato.riders.LocationStore;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.BrokenTable;
import com.indiaai.tomato.testing.NearbyRiders;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ApiTest
class ActorHookTests {

    private static final String BRIEF_REQUEST =
            """
            {"riders": 1, "restaurants": 1, "customers": 1, "near": {"lat": 28.6139, "lng": 77.2090}, "rider_capacity": 2}
            """;

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private LocationStore locations;

    @Test
    void answersInExactlyTheShapeOfTheBrief() {
        String body =
                post(BRIEF_REQUEST)
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();

        JsonNode json = JsonMapper.shared().readTree(body);
        assertThat(json.propertyNames())
                .containsExactlyInAnyOrder("riders", "restaurants", "customers");
        assertThat(json.at("/riders/0").propertyNames())
                .containsExactlyInAnyOrder("id", "token", "capacity");
        assertThat(json.at("/restaurants/0").propertyNames())
                .containsExactlyInAnyOrder("id", "token");
        assertThat(json.at("/customers/0").propertyNames())
                .containsExactlyInAnyOrder("id", "token");
        assertThat(json.at("/riders/0/capacity").intValue()).isEqualTo(2);
    }

    @Test
    void createsManyActorsWithWorkingTokens() {
        ActorsResponse actors =
                create(
                        "{\"riders\": 100, \"restaurants\": 50, \"customers\": 300, \"rider_capacity\": 1}");

        List<UUID> ids = new ArrayList<>();
        actors.riders().forEach(rider -> ids.add(rider.id()));
        actors.restaurants().forEach(restaurant -> ids.add(restaurant.id()));
        actors.customers().forEach(customer -> ids.add(customer.id()));
        assertThat(actors.riders()).hasSize(100).allMatch(rider -> rider.capacity() == 1);
        assertThat(new HashSet<>(ids)).hasSize(450);

        for (RiderActor rider : actors.riders()) {
            expectOwner(rider.token(), rider.id(), "RIDER");
        }
        for (Actor restaurant : actors.restaurants()) {
            expectOwner(restaurant.token(), restaurant.id(), "RESTAURANT");
        }
        for (Actor customer : actors.customers()) {
            expectOwner(customer.token(), customer.id(), "CUSTOMER");
        }
    }

    @Test
    void missingFieldsGetDefaults() {
        post("{}")
                .expectStatus()
                .isOk()
                .expectBody()
                .json("{\"riders\": [], \"restaurants\": [], \"customers\": []}");

        assertThat(create("{\"riders\": 1}").riders().getFirst().capacity()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"riders\": -1, \"customers\": 1}",
                "{\"riders\": 1001, \"customers\": 1}",
                "{\"restaurants\": 1001, \"customers\": 1}",
                "{\"customers\": 1001, \"riders\": 1}",
                "{\"rider_capacity\": 0, \"customers\": 1}",
                "{\"rider_capacity\": 11, \"customers\": 1}",
                "{\"near\": {\"lat\": 91, \"lng\": 0}, \"customers\": 1}"
            })
    void refusesValuesOutsideTheLimitsAndCreatesNothing(String body) {
        int before = accounts();

        post(body)
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("VALIDATION_FAILED");

        assertThat(accounts()).isEqualTo(before);
    }

    @Test
    void placesActorsWithinTwoKilometres() {
        ActorsResponse actors =
                create(
                        "{\"restaurants\": 200, \"customers\": 200, \"near\": {\"lat\": 28.6139, \"lng\": 77.2090}}");

        assertThat(distancesInMetres("restaurants", actors.restaurants()))
                .hasSize(200)
                .allMatch(metres -> metres <= 2005)
                .anyMatch(metres -> metres > 1000);
        assertThat(distancesInMetres("customers", actors.customers()))
                .hasSize(200)
                .allMatch(metres -> metres <= 2005);
    }

    @Test
    void newRidersAreOnlineWithinTwoKilometres() {
        GeoPoint centre = new GeoPoint(-33.8688, 151.2093);
        ActorsResponse actors =
                create("{\"riders\": 200, \"near\": {\"lat\": -33.8688, \"lng\": 151.2093}}");

        List<LocationStore.NearbyRider> online = NearbyRiders.findAll(locations, centre, 2005);

        assertThat(online)
                .extracting(LocationStore.NearbyRider::riderId)
                .containsExactlyInAnyOrderElementsOf(
                        actors.riders().stream().map(RiderActor::id).toList());
        assertThat(online).anyMatch(rider -> rider.metres() > 1000);
    }

    /** Riders and their positions are written before the customers. */
    @ParameterizedTest
    @ValueSource(strings = {"rider_locations", "customers"})
    void failureHalfwayCreatesNoActors(String broken) {
        int accountsBefore = accounts();
        int positionsBefore = positions();
        try (BrokenTable _ = new BrokenTable(jdbc, broken)) {
            post(BRIEF_REQUEST).expectStatus().isEqualTo(500);
        }
        assertThat(accounts()).isEqualTo(accountsBefore);
        assertThat(positions()).isEqualTo(positionsBefore);
    }

    private void expectOwner(String token, UUID id, String role) {
        client.get()
                .uri("/api/me")
                .header("Authorization", "Bearer " + token)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json("{\"id\": \"" + id + "\", \"role\": \"" + role + "\"}");
    }

    /** Haversine formula, independent of the code under test. */
    private List<Double> distancesInMetres(String table, List<Actor> actors) {
        return jdbc.sql(
                        """
                        SELECT 2 * 6371000 * asin(sqrt(
                                   power(sind((lat - 28.6139) / 2), 2)
                                   + cosd(28.6139) * cosd(lat) * power(sind((lng - 77.2090) / 2), 2)))
                        FROM %s WHERE id IN (:ids)
                        """
                                .formatted(table))
                .param("ids", actors.stream().map(Actor::id).toList())
                .query(Double.class)
                .list();
    }

    private int positions() {
        return jdbc.sql("SELECT count(*) FROM rider_locations").query(Integer.class).single();
    }

    private int accounts() {
        return jdbc.sql("SELECT count(*) FROM accounts").query(Integer.class).single();
    }

    private ActorsResponse create(String body) {
        return post(body)
                .expectStatus()
                .isOk()
                .expectBody(ActorsResponse.class)
                .returnResult()
                .getResponseBody();
    }

    private RestTestClient.ResponseSpec post(String body) {
        return client.post()
                .uri("/api/eval/actors")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange();
    }
}
