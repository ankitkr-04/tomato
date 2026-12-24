package com.indiaai.tomato.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.TestUsers.User;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A client that reads the stream line by line, as {@code curl -N} does. */
final class TestStream implements AutoCloseable {

    record Event(String name, JsonNode data) {}

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final Event END = new Event("end of stream", null);

    private final HttpResponse<InputStream> response;
    private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();

    TestStream(int port, User caller, UUID order) throws IOException, InterruptedException {
        response =
                HTTP.send(
                        HttpRequest.newBuilder(
                                        URI.create(
                                                "http://localhost:"
                                                        + port
                                                        + "/api/orders/"
                                                        + order
                                                        + "/track"))
                                .header("Authorization", "Bearer " + caller.token())
                                .header("Accept", "text/event-stream")
                                .build(),
                        HttpResponse.BodyHandlers.ofInputStream());
        if (status() == 200) {
            Thread.startVirtualThread(this::read);
        }
    }

    private void read() {
        try (BufferedReader lines =
                new BufferedReader(
                        new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String name = null;
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.startsWith("event:")) {
                    name = line.substring("event:".length()).strip();
                } else if (line.startsWith("data:")) {
                    events.add(
                            new Event(
                                    name,
                                    JsonMapper.shared()
                                            .readTree(line.substring("data:".length()))));
                }
            }
        } catch (IOException _) {
            // The test has closed the stream, or the server has cut it.
        }
        events.add(END);
    }

    int status() {
        return response.statusCode();
    }

    HttpResponse<InputStream> response() {
        return response;
    }

    /** The next event, which must have this name. */
    JsonNode next(String expectedName) throws InterruptedException {
        Event event = events.poll(5, TimeUnit.SECONDS);
        assertThat(event).as("an event").isNotNull();
        assertThat(event.name()).isEqualTo(expectedName);
        return event.data();
    }

    void expectStatus(String status) throws InterruptedException {
        assertThat(next("status").path("status").asString()).isEqualTo(status);
    }

    void expectEnd() throws InterruptedException {
        next(END.name());
    }

    void expectSilence() throws InterruptedException {
        assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Override
    public void close() throws IOException {
        response.body().close();
    }
}
