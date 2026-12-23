package com.indiaai.tomato.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.ApiTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

@ApiTest
class LoginTests {

    @Autowired private RestTestClient client;
    @Autowired private PasswordHasher passwords;

    @Test
    void returnsAWorkingTokenForADay() {
        AuthController.LoginResponse login =
                login(ApiTest.ADMIN, ApiTest.ADMIN_PASSWORD)
                        .expectStatus()
                        .isOk()
                        .expectBody(AuthController.LoginResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(login.user().role()).isEqualTo(Role.ADMIN);
        assertThat(Duration.between(Instant.now(), login.expiresAt()))
                .isBetween(Duration.ofHours(24).minusMinutes(1), Duration.ofHours(24));
        client.get()
                .uri("/api/me")
                .header("Authorization", "Bearer " + login.token())
                .exchange()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(login.user().id().toString())
                .jsonPath("$.role")
                .isEqualTo("ADMIN");
    }

    @Test
    void usernameIgnoresCase() {
        login("Root.Admin", ApiTest.ADMIN_PASSWORD).expectStatus().isOk();
    }

    @Test
    void wrongPasswordAndUnknownUserAreIndistinguishable() {
        String wrongPassword = refusal(ApiTest.ADMIN, "not the password");
        String unknownUser = refusal("nobody.here", "not the password");

        assertThat(wrongPassword).contains("INVALID_CREDENTIALS").isEqualTo(unknownUser);
    }

    @Test
    void refusesMalformedInput() {
        login("a", ApiTest.ADMIN_PASSWORD).expectStatus().isBadRequest();
        login("null\0byte", ApiTest.ADMIN_PASSWORD).expectStatus().isBadRequest();
        login(ApiTest.ADMIN, "x".repeat(129)).expectStatus().isBadRequest();
    }

    @Test
    void refusesLoginsWhileAllHashSlotsAreTaken() throws Exception {
        CountDownLatch slotsTaken = new CountDownLatch(PasswordHasher.MAX_PARALLEL);
        CountDownLatch finish = new CountDownLatch(1);
        Thread[] holders = new Thread[PasswordHasher.MAX_PARALLEL];
        try {
            for (int i = 0; i < holders.length; i++) {
                holders[i] =
                        Thread.ofVirtual()
                                .start(() ->
                                        passwords.limited(() -> {
                                            slotsTaken.countDown();
                                            return await(finish);
                                        }));
            }
            assertThat(slotsTaken.await(10, TimeUnit.SECONDS)).isTrue();

            // An unknown user must need a slot too, otherwise it would be told apart here.
            login("nobody.here", "not the password")
                    .expectStatus()
                    .isEqualTo(503)
                    .expectHeader()
                    .valueEquals("Retry-After", "1")
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo("BUSY");
            login(ApiTest.ADMIN, ApiTest.ADMIN_PASSWORD).expectStatus().isEqualTo(503);
        } finally {
            finish.countDown();
        }
        for (Thread holder : holders) {
            holder.join();
        }
        login(ApiTest.ADMIN, ApiTest.ADMIN_PASSWORD).expectStatus().isOk();
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private String refusal(String username, String password) {
        return login(username, password)
                .expectStatus()
                .isUnauthorized()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
    }

    private RestTestClient.ResponseSpec login(String username, String password) {
        return client.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", username, "password", password))
                .exchange();
    }
}
