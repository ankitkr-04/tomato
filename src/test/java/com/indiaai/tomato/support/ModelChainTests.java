package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.FakeProvider.Response;
import com.indiaai.tomato.support.ModelChain.Answer;
import com.indiaai.tomato.support.ModelChain.Deadline;
import com.indiaai.tomato.support.ModelClient.Prompt;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** Two models of one provider and one of another, over real HTTP, with a clock to turn. */
@Tag("fast")
class ModelChainTests {

    private static final Prompt PROMPT = new Prompt("Be short.", "Where?", List.of());
    private static final Duration NEXT_MODEL_AFTER = Duration.ofMillis(500);

    private final FakeProvider provider = new FakeProvider();
    private Instant now = Instant.parse("2026-12-25T13:00:00Z");
    private final ModelClient client = new ModelClient(settings(), json());
    private final ModelChain chain = new ModelChain(client, settings(), () -> now);

    @AfterEach
    void stop() {
        client.stop();
        provider.close();
    }

    static Stream<Named<Response>> uselessAnswers() {
        return Stream.of(
                Named.of("overloaded", FakeProvider.status(503)),
                Named.of("over its limit", FakeProvider.status(429)),
                Named.of("wrong key", FakeProvider.status(401)),
                Named.of("wrong request", FakeProvider.status(400)),
                Named.of("silent", FakeProvider.hang()),
                Named.of("no JSON", new Response(200, "<html>", false)),
                Named.of("other JSON", new Response(200, "[]", false)),
                Named.of("nothing", new Response(200, "", false)),
                Named.of("empty text", FakeProvider.text(" ")),
                Named.of("cut off", FakeProvider.cutOff("Your order is")),
                Named.of("endless", new Response(200, "x".repeat(200_000), false)));
    }

    @ParameterizedTest
    @MethodSource("uselessAnswers")
    void theNextModelAnswersAndTheFailedOneIsPaused(Response useless) {
        provider.answer(request -> request.model().equals("first") ? useless : text());

        assertThat(askedModel()).contains("second");
        assertThat(askedModel()).contains("second");
        assertThat(models()).containsExactly("first", "second", "second");

        now = now.plusSeconds(30);
        assertThat(askedModel()).contains("second");
        assertThat(models()).endsWith("first", "second");

        // The second failure in a row pauses it for a minute.
        now = now.plusSeconds(59);
        askedModel();
        assertThat(models()).endsWith("second", "second");
    }

    @Test
    void aModelThatWorksAgainIsAskedAgain() {
        provider.answer(_ -> FakeProvider.status(503));
        assertThat(askedModel()).isEmpty();
        assertThat(models()).containsExactly("first", "second", "third");

        assertThat(askedModel()).isEmpty();
        assertThat(models()).as("all are paused").hasSize(3);

        now = now.plusSeconds(30);
        provider.answer(_ -> text());
        assertThat(askedModel()).contains("first");
    }

    @Test
    void aSlowModelMayStillAnswerWhileTheNextIsAsked() {
        provider.answer(request ->
                request.model().equals("first") ? after(800, text()) : FakeProvider.hang());

        assertThat(askedModel()).contains("first");
        assertThat(models()).containsExactly("first", "second");

        // Its silence had paused it, and its answer ends that.
        provider.answer(_ -> text());
        assertThat(askedModel()).contains("first");
    }

    @Test
    void theFirstAnswerCounts() {
        provider.answer(request ->
                request.model().equals("first") ? after(2000, text()) : after(100, text()));
        long start = System.nanoTime();

        assertThat(askedModel()).contains("second");

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isBetween(Duration.ofMillis(550), Duration.ofMillis(1500));
        assertThat(models()).containsExactly("first", "second");
    }

    @Test
    void twoSilentModelsLeaveTimeForTheThird() {
        provider.answer(request -> request.model().equals("third") ? text() : FakeProvider.hang());

        assertThat(askedModel()).contains("third");
        assertThat(askedModel()).contains("third");
        assertThat(models()).as("both are paused").endsWith("third", "third");
    }

    /** Otherwise one bad moment of the provider would use up the free limit of every model. */
    @Test
    void theNextIsNotAskedEarlierBecauseAnOlderOneFails() {
        provider.answer(request ->
                request.model().equals("first")
                        ? after(600, FakeProvider.status(503))
                        : after(300, text()));

        assertThat(askedModel()).contains("second");
        assertThat(models()).containsExactly("first", "second");
    }

    @Test
    void stopsAtTheDeadlineEvenIfMoreModelsAreLeft() {
        provider.answer(_ -> FakeProvider.hang());
        long start = System.nanoTime();

        Optional<Answer> answer = chain.ask(PROMPT, Deadline.in(Duration.ofMillis(900)));

        assertThat(answer).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isBetween(Duration.ofMillis(850), Duration.ofMillis(1400));
        assertThat(models()).containsExactly("first", "second");
        // The second was silent for 400 of 500 ms only, which proves nothing.
        provider.answer(_ -> text());
        assertThat(askedModel()).contains("second");
    }

    @Test
    void eachProviderGetsItsOwnKeyAndThinking() {
        provider.answer(
                request -> request.model().equals("third") ? text() : FakeProvider.status(503));

        assertThat(askedModel()).contains("third");

        assertThat(provider.requests().getFirst().authorization()).isEqualTo("Bearer g-key");
        assertThat(provider.requests().getLast().authorization()).isEqualTo("Bearer o-key");
        assertThat(provider.requests().getLast().body())
                .isEqualTo(
                        json().valueToTree(
                                        Map.of(
                                                "model",
                                                "third",
                                                "messages",
                                                List.of(
                                                        Map.of(
                                                                "role",
                                                                "system",
                                                                "content",
                                                                "Be short."),
                                                        Map.of(
                                                                "role", "user", "content",
                                                                "Where?")),
                                                "max_completion_tokens",
                                                300,
                                                "reasoning_effort",
                                                "none")));
    }

    @Test
    void describesTheToolsThatAreOffered() {
        provider.answer(_ -> FakeProvider.tool("get_rider_search", "{\"order_id\": \"x\"}"));

        Optional<Answer> answer =
                chain.ask(
                        new Prompt("Be short.", "Who?", List.of(Tool.GET_RIDER_SEARCH)),
                        Deadline.in(Duration.ofSeconds(3)));

        assertThat(answer.orElseThrow().reply().toolName()).isEqualTo("get_rider_search");
        assertThat(provider.requests().getFirst().body().at("/tools/0/function/name").asString())
                .isEqualTo("get_rider_search");
    }

    private static Response text() {
        return FakeProvider.text("On its way.");
    }

    /** Runs in a thread of the provider. */
    private static Response after(int millis, Response response) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
        return response;
    }

    private Optional<String> askedModel() {
        return chain.ask(PROMPT, Deadline.in(Duration.ofSeconds(3)))
                .map(answer -> answer.model().name());
    }

    private List<String> models() {
        return provider.requests().stream().map(FakeProvider.Request::model).toList();
    }

    private static JsonMapper json() {
        return JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .build();
    }

    private SupportProperties settings() {
        return new SupportProperties(
                List.of("gemini", "openai", "none"),
                new SupportProperties.Provider(
                        provider.url(), "g-key", List.of("first", "second"), "minimal"),
                new SupportProperties.Provider(provider.url(), "o-key", List.of("third"), "none"),
                Duration.ofSeconds(3),
                NEXT_MODEL_AFTER,
                10,
                Duration.ofSeconds(30),
                Duration.ofMinutes(10),
                300,
                Duration.ofMinutes(2),
                Duration.ofMinutes(10),
                Duration.ofMinutes(5),
                ZoneId.of("Asia/Kolkata"));
    }
}
