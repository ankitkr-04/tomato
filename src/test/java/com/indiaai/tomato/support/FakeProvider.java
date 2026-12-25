package com.indiaai.tomato.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A real HTTP server that plays Gemini or OpenAI, so the real client is tested. */
final class FakeProvider implements AutoCloseable {

    record Request(String path, String authorization, JsonNode body) {

        String model() {
            return body.path("model").asString();
        }

        /** The part that differs for each question. */
        String input() {
            return body.path("messages").path(1).path("content").asString();
        }
    }

    /** {@code hangs}: accepts the request and says nothing until {@link #release}. */
    record Response(int status, String body, boolean hangs) {}

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile Function<Request, Response> behaviour = _ -> status(500);
    private volatile CountDownLatch held = new CountDownLatch(1);

    FakeProvider() {
        try {
            server =
                    HttpServer.create(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    /** Forgets earlier requests. */
    void answer(Function<Request, Response> newBehaviour) {
        release();
        requests.clear();
        held = new CountDownLatch(1);
        behaviour = newBehaviour;
    }

    List<Request> requests() {
        return requests;
    }

    void release() {
        held.countDown();
    }

    static Response text(String text) {
        return message(Map.of("content", text), "stop");
    }

    static Response cutOff(String text) {
        return message(Map.of("content", text), "length");
    }

    static Response tool(String name, String arguments) {
        return message(
                Map.of(
                        "tool_calls",
                        List.of(Map.of("function", Map.of("name", name, "arguments", arguments)))),
                "tool_calls");
    }

    static Response message(Map<String, Object> message, String finishReason) {
        return new Response(
                200,
                JsonMapper.shared()
                        .writeValueAsString(
                                Map.of(
                                        "choices",
                                        List.of(
                                                Map.of(
                                                        "message",
                                                        message,
                                                        "finish_reason",
                                                        finishReason)))),
                false);
    }

    static Response status(int status) {
        return new Response(status, "{}", false);
    }

    static Response hang() {
        return new Response(200, "", true);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            Request request =
                    new Request(
                            exchange.getRequestURI().getPath(),
                            exchange.getRequestHeaders().getFirst("Authorization"),
                            JsonMapper.shared().readTree(exchange.getRequestBody()));
            CountDownLatch latch = held;
            requests.add(request);
            Response response = behaviour.apply(request);
            if (response.hangs()) {
                latch.await();
                return;
            }
            byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status(), body.length);
            exchange.getResponseBody().write(body);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        release();
        server.stop(0);
    }
}
