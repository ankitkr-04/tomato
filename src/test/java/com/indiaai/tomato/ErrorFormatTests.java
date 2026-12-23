package com.indiaai.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.TestUsers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The 401, 409, 500 and 503 answers are checked where they are caused. */
@ApiTest
class ErrorFormatTests {

    @Autowired private RestTestClient client;
    @Autowired private TestUsers users;

    private String adminToken;
    private String customerToken;

    @BeforeEach
    void createUsers() {
        adminToken = users.create(Role.ADMIN).token();
        customerToken = users.create(Role.CUSTOMER).token();
    }

    @Test
    void brokenJsonAndWrongTypes() {
        expect(post("/api/users", adminToken, "{not json"), 400, "MALFORMED_REQUEST");
        expect(post("/api/users", adminToken, "{\"role\": \"PIRATE\"}"), 400, "MALFORMED_REQUEST");
        expect(post("/api/users", adminToken, ""), 400, "MALFORMED_REQUEST");
    }

    @Test
    void refusedRole() {
        expect(post("/api/users", customerToken, "{}"), 403, "FORBIDDEN");
    }

    @Test
    void unknownRoute() {
        expect(request(HttpMethod.GET, "/api/unknown", customerToken).exchange(), 404, "NOT_FOUND");
        expect(request(HttpMethod.GET, "/error", customerToken).exchange(), 404, "NOT_FOUND");
    }

    @Test
    void wrongMethod() {
        expect(
                request(HttpMethod.DELETE, "/api/me", customerToken).exchange(),
                405,
                "METHOD_NOT_ALLOWED");
    }

    @Test
    void unsupportedFormats() {
        expect(
                request(HttpMethod.POST, "/api/users", adminToken)
                        .contentType(MediaType.TEXT_PLAIN)
                        .body("hello")
                        .exchange(),
                415,
                "UNSUPPORTED_MEDIA_TYPE");
        expect(
                request(HttpMethod.GET, "/api/me", customerToken)
                        .accept(MediaType.IMAGE_PNG)
                        .exchange(),
                406,
                "NOT_ACCEPTABLE");
    }

    @Test
    void bodyLimit() {
        expect(post("/api/users", adminToken, bodyOf(65_536)), 400, "VALIDATION_FAILED");
        expect(post("/api/users", adminToken, bodyOf(65_537)), 413, "PAYLOAD_TOO_LARGE");
    }

    private static String bodyOf(int bytes) {
        return "{}" + " ".repeat(bytes - 2);
    }

    @Test
    void urlRefusedBeforeSpringMvc() {
        expect(
                request(HttpMethod.GET, "/api/me;x=1", customerToken).exchange(),
                400,
                "MALFORMED_REQUEST");
    }

    private static void expect(RestTestClient.ResponseSpec response, int status, String code) {
        response.expectStatus()
                .isEqualTo(status)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo("about:blank")
                .jsonPath("$.title")
                .value(String.class, title -> assertThat(title).isNotBlank())
                .jsonPath("$.status")
                .isEqualTo(status)
                .jsonPath("$.detail")
                .value(
                        String.class,
                        detail -> assertThat(detail).doesNotContain("Exception", "com.", "org."))
                .jsonPath("$.code")
                .isEqualTo(code);
    }

    private RestTestClient.ResponseSpec post(String path, String token, String body) {
        return request(HttpMethod.POST, path, token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange();
    }

    private RestTestClient.RequestBodySpec request(HttpMethod method, String path, String token) {
        return client.method(method).uri(path).header("Authorization", "Bearer " + token);
    }
}
