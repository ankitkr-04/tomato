package com.indiaai.tomato;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.testing.ApiTest;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

@ApiTest
class DocsAndHealthTests {

    @Autowired private RestTestClient client;

    @Test
    void docsLeadToThePage() {
        client.get().uri("/docs").exchange().expectStatus().is3xxRedirection();
        client.get().uri("/swagger-ui/index.html").exchange().expectStatus().isOk();
    }

    @Test
    void descriptionCoversLoginErrorsAndJsonNames() {
        client.get()
                .uri("/v3/api-docs")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.components.securitySchemes.bearer.scheme")
                .isEqualTo("bearer")
                .jsonPath("$.paths['/api/me'].get.security[0].bearer")
                .exists()
                .jsonPath("$.paths['/api/me'].get.parameters")
                .doesNotExist()
                .jsonPath("$.paths['/api/me'].get.responses['401']")
                .exists()
                .jsonPath("$.paths['/api/auth/login'].post.security")
                .doesNotExist()
                .jsonPath("$.paths['/api/auth/login'].post.summary")
                .isEqualTo("Log in")
                .jsonPath("$.components.schemas.Problem.properties.code")
                .exists()
                .jsonPath("$.components.schemas.LoginResponse.properties.expires_at")
                .exists()
                .jsonPath("$.components.schemas.ActorsRequest.properties.rider_capacity")
                .exists();
    }

    /** Written by hand from the specifications. A new endpoint fails until it is added here. */
    @Test
    void descriptionListsEveryStatusOfEveryEndpoint() {
        Map<String, String> expected =
                Map.ofEntries(
                        entry("post /api/auth/login", "200 400 401 503"),
                        entry("get /api/me", "200 401 429"),
                        entry("post /api/users", "201 400 401 403 409 429 503"),
                        entry("post /api/eval/actors", "200 400 503"),
                        entry("post /api/orders", "200 201 400 401 403 422 429 503"),
                        entry("get /api/orders/{id}", "200 400 401 404 429 503"),
                        entry("post /api/orders/{id}/status", "200 400 401 403 404 409 429 503"),
                        entry("get /api/orders/{id}/track", "200 400 401 403 404 429 503"),
                        entry("post /api/payments/webhook", "200 400 401 404 409 422 503"),
                        entry("post /api/support/ask", "200 400 401 404 429 503"),
                        entry("get /api/support/delays", "200 401 403 429 503"),
                        entry("get /api/dispatch/surge", "200 401 403 429 503"),
                        entry("post /api/riders/{id}/location", "200 400 401 403 429 503"),
                        entry("get /api/riders/{id}/offers", "200 400 401 403 429 503"),
                        entry(
                                "post /api/riders/{id}/offers/{offerId}/accept",
                                "200 400 401 403 404 409 429 503"));

        Map<String, String> described = new HashMap<>();
        readDescription()
                .path("paths")
                .forEachEntry((path, methods) ->
                        methods.forEachEntry((method, operation) ->
                                described.put(
                                        method + " " + path,
                                        String.join(
                                                " ",
                                                operation.path("responses").propertyNames()))));

        assertThat(described).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void descriptionNamesTheCodesAndTheBodyOfAnAnswer() {
        JsonNode paths = readDescription().path("paths");
        assertThat(
                        paths.at(
                                        "/~1api~1riders~1{id}~1offers~1{offerId}~1accept/post/responses/409/description")
                                .asString())
                .contains("`OFFER_EXPIRED`", "`OFFER_UNAVAILABLE`");
        assertThat(paths.at("/~1api~1orders~1{id}~1track/get/responses/429/description").asString())
                .contains("`TOO_MANY_STREAMS`", "`TOO_MANY_REQUESTS`");
        assertThat(paths.at("/~1api~1orders/post/responses/201/content").findValuesAsString("$ref"))
                .containsExactly("#/components/schemas/Order");
        assertThat(
                        paths.at(
                                        "/~1api~1orders~1{id}~1track/get/responses/200/content/text~1event-stream/schema/$ref")
                                .asString())
                .isEqualTo("#/components/schemas/TrackingState");
    }

    private JsonNode readDescription() {
        return client.get()
                .uri("/v3/api-docs")
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
    }

    @Test
    void healthShowsOnlyTheStatus() {
        client.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json("{\"status\": \"UP\"}", JsonCompareMode.STRICT);
    }

    @Test
    void otherManagementEndpointsStayClosed() {
        for (String path : new String[] {"/actuator", "/actuator/env", "/actuator/heapdump"}) {
            client.get().uri(path).exchange().expectStatus().isUnauthorized();
        }
    }
}
