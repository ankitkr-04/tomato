package com.indiaai.tomato;

import com.indiaai.tomato.support.ApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;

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
