package com.indiaai.tomato.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestDatabase;
import com.indiaai.tomato.testing.TestUsers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Runs without a profile, like the server, so it also proves that the hook is off by default. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "tomato.auth.jwt-secret=" + ApiTest.SECRET,
            "tomato.payments.webhook-secret=" + ApiTest.WEBHOOK_SECRET,
            // It shares the database with other tests, which run each step themselves.
            "tomato.dispatch.workers=0",
            "tomato.orders.unpaid-for=0s"
        })
@AutoConfigureRestTestClient
@Import({TestDatabase.class, TestUsers.class})
class ActorHookDisabledTests {

    @Autowired private RestTestClient client;
    @Autowired private TestUsers users;

    @Test
    void behavesLikeAnUnknownRoute() {
        String token = users.create(Role.CUSTOMER).token();

        assertSameAnswer(401, "Basic none");
        assertSameAnswer(404, "Bearer " + token);
    }

    private void assertSameAnswer(int status, String authorization) {
        EntityExchangeResult<String> hook = post("/api/eval/actors", authorization);
        EntityExchangeResult<String> unknown = post("/api/never/existed", authorization);

        assertThat(hook.getStatus().value()).isEqualTo(status);
        assertThat(unknown.getStatus().value()).isEqualTo(status);
        assertThat(hook.getResponseBody()).isEqualTo(unknown.getResponseBody());
    }

    private EntityExchangeResult<String> post(String path, String authorization) {
        return client.post()
                .uri(path)
                .header("Authorization", authorization)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"riders\": 1}")
                .exchange()
                .returnResult(String.class);
    }
}
