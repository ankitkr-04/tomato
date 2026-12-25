package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.testing.ApiTest;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A list of providers that does not end with none. */
@ApiTest
@Import(TestSupport.class)
class NoFixedTextTests {

    private static final FakeProvider PROVIDER = new FakeProvider();

    @DynamicPropertySource
    static void useTheFakeProvider(DynamicPropertyRegistry settings) {
        settings.add("tomato.support.providers", () -> "openai");
        settings.add("tomato.support.openai.base-url", PROVIDER::url);
        settings.add("tomato.support.openai.api-key", () -> "secret-key");
        settings.add("tomato.support.pause", () -> "1ms");
        settings.add("tomato.support.max-pause", () -> "1ms");
    }

    @AfterAll
    static void stop() {
        PROVIDER.close();
    }

    @Autowired private TestSupport support;

    @Test
    void aFailureOrARefusedTextIsAnError() {
        UUID order = support.order(OrderStatus.ACCEPTED, 5, 4);

        PROVIDER.answer(_ -> FakeProvider.status(503));
        expectNoAnswer(order);
        PROVIDER.answer(_ -> FakeProvider.text("Your order was delivered."));
        expectNoAnswer(order);

        PROVIDER.answer(_ -> FakeProvider.text("The kitchen is preparing your food."));
        assertThat(support.ask(support.customer, "where?", order).path("answered_by").asString())
                .isEqualTo("MODEL");
        assertThat(PROVIDER.requests().getFirst().model()).isEqualTo("gpt-6-luna");
    }

    @Test
    void aCustomerWithoutOrdersStillGetsAnAnswer() {
        assertThat(support.ask(support.stranger(), "where?", null).path("answer").asString())
                .isEqualTo("You have no orders yet.");
    }

    private void expectNoAnswer(UUID order) {
        support.post(
                        support.customer,
                        "{\"question\": \"where?\", \"order_id\": \"" + order + "\"}")
                .expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("AI_UNAVAILABLE");
    }
}
