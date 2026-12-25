package com.indiaai.tomato.support;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.PreDestroy;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sends one request in the chat format that Gemini and OpenAI both understand. */
@Component
class ModelClient {

    private static final int OK = 200;
    private static final int MAX_RESPONSE_BYTES = 65_536;

    /** What a model is asked. {@code tools} may be empty. */
    record Prompt(String instructions, String input, List<Tool> tools) {}

    /** One of the two is null. The tool has the name that the model gave, known or not. */
    record Reply(String text, String toolName, int tokens) {}

    private record Request(
            String model,
            List<Message> messages,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ToolDescription> tools,
            int maxCompletionTokens,
            String reasoningEffort) {}

    private record Message(String role, String content) {}

    private record ToolDescription(String type, Function function) {}

    private record Function(String name, String description, Map<String, Object> parameters) {}

    private static final Map<String, Object> NO_PARAMETERS =
            Map.of("type", "object", "properties", Map.of());

    private final HttpClient http;
    private final JsonMapper jsonMapper;
    private final int maxAnswerTokens;

    ModelClient(SupportProperties settings, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        this.maxAnswerTokens = settings.maxAnswerTokens();
        http = HttpClient.newBuilder().connectTimeout(settings.deadline()).build();
    }

    @PreDestroy
    void stop() {
        http.shutdownNow();
    }

    /**
     * Has no time limit of its own: whoever asks cancels it. Read the outcome with {@link #result}.
     */
    CompletableFuture<Reply> ask(Model model, Prompt prompt) {
        Request body =
                new Request(
                        model.name(),
                        List.of(
                                new Message("system", prompt.instructions()),
                                new Message("user", prompt.input())),
                        prompt.tools().stream().map(ModelClient::describe).toList(),
                        maxAnswerTokens,
                        model.thinking());
        HttpRequest request =
                HttpRequest.newBuilder(model.url())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey())
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .POST(
                                HttpRequest.BodyPublishers.ofByteArray(
                                        jsonMapper.writeValueAsBytes(body)))
                        .build();
        return http.sendAsync(
                        request,
                        HttpResponse.BodyHandlers.limiting(
                                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
                                MAX_RESPONSE_BYTES))
                .thenApply(this::toReply);
    }

    /** For an answer that has arrived. */
    static Reply result(CompletableFuture<Reply> finished) throws ModelFailure {
        try {
            return finished.join();
        } catch (CompletionException exception) {
            if (exception.getCause() instanceof ModelFailure failure) {
                throw failure;
            }
            // Without the message: it could repeat a part of the request.
            throw ModelFailure.broken(exception.getCause().getClass().getSimpleName());
        }
    }

    private Reply toReply(HttpResponse<String> response) {
        try {
            if (response.statusCode() != OK) {
                throw ModelFailure.status(response.statusCode());
            }
            return read(response.body());
        } catch (ModelFailure failure) {
            throw new CompletionException(failure);
        }
    }

    private Reply read(String body) throws ModelFailure {
        JsonNode answer;
        try {
            answer = jsonMapper.readTree(body);
        } catch (JacksonException _) {
            throw ModelFailure.broken("no JSON");
        }
        JsonNode choice = answer.path("choices").path(0);
        JsonNode message = choice.path("message");
        int tokens = answer.path("usage").path("total_tokens").asInt(0);
        String text = message.path("content").asString("").strip();
        if (!text.isEmpty()) {
            if (choice.path("finish_reason").asString("").equals("length")) {
                throw ModelFailure.broken("cut off");
            }
            return new Reply(text, null, tokens);
        }
        String tool = message.path("tool_calls").path(0).path("function").path("name").asString("");
        if (tool.isEmpty()) {
            throw ModelFailure.broken("neither text nor tool");
        }
        return new Reply(null, tool, tokens);
    }

    private static ToolDescription describe(Tool tool) {
        return new ToolDescription(
                "function", new Function(tool.apiName(), tool.description(), NO_PARAMETERS));
    }
}
