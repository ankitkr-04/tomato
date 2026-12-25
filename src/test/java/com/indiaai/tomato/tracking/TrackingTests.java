package com.indiaai.tomato.tracking;

import static com.indiaai.tomato.orders.OrderStatus.ACCEPTED;
import static com.indiaai.tomato.orders.OrderStatus.CANCELLED;
import static com.indiaai.tomato.orders.OrderStatus.DELIVERED;
import static com.indiaai.tomato.orders.OrderStatus.DELIVERY_FAILED;
import static com.indiaai.tomato.orders.OrderStatus.PICKED_UP;
import static com.indiaai.tomato.orders.OrderStatus.PLACED;
import static com.indiaai.tomato.orders.OrderStatus.READY;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/** The restaurant is at 12.95, 77.61 and the customer at 12.9, 77.6. Each test refreshes itself. */
@ApiTest
@Import(TestTracking.class)
@ExtendWith(OutputCaptureExtension.class)
class TrackingTests {

    @Autowired private TestTracking tracking;
    @Autowired private Tracker tracker;
    @Autowired private OpenStreams streams;
    @Autowired private TestUsers users;
    @Autowired private JdbcClient jdbc;
    @Autowired private RestTestClient client;

    @BeforeEach
    void startWithoutOldOrders() {
        tracking.orders.takeOldOrdersFromTheRider();
    }

    @AfterEach
    void endAllStreams() {
        streams.closeAll();
        streams.acceptNew();
    }

    @Test
    void theFirstEventHasTheWholeState() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        tracking.ping(tracking.rider, 12.91);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            JsonNode state = stream.next("status");

            assertThat(state.propertyNames())
                    .containsExactly("order_id", "status", "rider_location", "eta");
            assertThat(state.path("order_id").asString()).isEqualTo(order.toString());
            assertThat(state.path("status").asString()).isEqualTo("PICKED_UP");
            JsonNode position = state.path("rider_location");
            assertThat(position.propertyNames()).containsExactly("lat", "lng", "received_at");
            assertThat(position.path("lat").asDouble()).isEqualTo(12.91);
            assertThat(position.path("lng").asDouble()).isEqualTo(77.6);
            assertThat(Instant.parse(position.path("received_at").asString()))
                    .isBetween(Instant.now().minusSeconds(30), Instant.now().plusSeconds(1));
            JsonNode eta = state.path("eta");
            assertThat(eta.propertyNames()).containsExactly("seconds", "arrives_at", "uncertain");
            // 0.01 degrees are 1.112 km, times 1.4 at 20 km/h.
            assertThat(eta.path("seconds").asInt()).isEqualTo(280);
            assertThat(Instant.parse(eta.path("arrives_at").asString()))
                    .isBetween(Instant.now().plusSeconds(240), Instant.now().plusSeconds(281));
            assertThat(eta.path("uncertain").asBoolean()).isFalse();
        }
    }

    /** Support has its own words for the arrival, but must not have its own estimate. */
    @Test
    void supportNamesTheSameArrival() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        tracking.ping(tracking.rider, 12.93);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            JsonNode eta = stream.next("status").path("eta");
            JsonNode arrival = arrivalInSupport(order);

            assertThat(eta.path("seconds").asInt()).isEqualTo(841);
            assertThat(arrival.path("minutes_left").asInt()).isEqualTo(14);
            // Support rounds to whole minutes.
            Instant arrivesAt = Instant.parse(eta.path("arrives_at").asString());
            DateTimeFormatter clock =
                    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Asia/Kolkata"));
            assertThat(arrival.path("clock_time").asString())
                    .matches(time ->
                            time.endsWith(clock.format(arrivesAt))
                                    || time.endsWith(clock.format(arrivesAt.plusSeconds(60)))
                                    || time.endsWith(clock.format(arrivesAt.minusSeconds(60))));
        }
    }

    /** One rider brings both. The other customer lives on the way, and a stop there takes time. */
    @Test
    void theArrivalCountsTheCustomerWhoComesFirst() throws Exception {
        UUID second = tracking.order(PICKED_UP);
        UUID first = tracking.order(PICKED_UP);
        jdbc.sql("UPDATE orders SET lat = 12.92 WHERE id = :id").param("id", first).update();
        tracking.ping(tracking.rider, 12.93);
        try (TestStream stream = tracking.watch(tracking.orders.customer, second)) {
            tracker.refresh();
            // 280.2 to the first, 120 at the door, 560.4 to the second.
            assertThat(stream.next("status").at("/eta/seconds").asInt()).isEqualTo(961);
            assertThat(arrivalInSupport(second).path("minutes_left").asInt()).isEqualTo(16);

            tracking.change(tracking.rider, first, "DELIVERED");
            tracking.ping(tracking.rider, 12.92);
            tracker.refresh();
            assertThat(stream.next("location").at("/eta/seconds").asInt()).isEqualTo(560);
            assertThat(arrivalInSupport(second).path("minutes_left").asInt()).isEqualTo(9);
        }
    }

    private JsonNode arrivalInSupport(UUID order) {
        return client.post()
                .uri("/api/support/ask")
                .header("Authorization", "Bearer " + tracking.orders.customer.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"question\": \"when?\", \"order_id\": \"" + order + "\"}")
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody()
                .at("/facts/arrival");
    }

    @Test
    void theHeadersKeepProxiesFromHoldingEventsBack() throws Exception {
        UUID order = tracking.order(PLACED);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            assertThat(stream.response().headers().firstValue("Content-Type"))
                    .contains("text/event-stream");
            assertThat(stream.response().headers().firstValue("Cache-Control"))
                    .contains("no-cache, no-transform");
            assertThat(stream.response().headers().firstValue("X-Accel-Buffering")).contains("no");
        }
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void positionAndArrivalTimeAreThereOnlyWhenTheyMeanSomething(OrderStatus status)
            throws Exception {
        boolean hasRider = List.of(READY, PICKED_UP).contains(status);
        boolean hasEta = hasRider || status == ACCEPTED;
        boolean isOver = List.of(DELIVERED, CANCELLED, DELIVERY_FAILED).contains(status);
        UUID order = tracking.order(status);
        tracking.ping(tracking.rider, 12.94);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            JsonNode state = stream.next("status");

            assertThat(state.path("status").asString()).isEqualTo(status.name());
            assertThat(state.path("rider_location").isNull()).isEqualTo(!hasRider);
            assertThat(state.path("eta").isNull()).isEqualTo(!hasEta);
            if (isOver) {
                stream.expectEnd();
                assertThat(streams.all()).isEmpty();
            } else {
                stream.expectSilence();
            }
        }
    }

    @Test
    void anOrderIsFollowedFromThePaymentToTheDoor(CapturedOutput output) throws Exception {
        UUID order = tracking.order(PLACED);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            stream.expectStatus("PLACED");

            tracking.pay(order);
            tracking.change(tracking.orders.restaurant, order, "READY");
            tracker.refresh();
            stream.expectStatus("ACCEPTED");
            stream.expectStatus("READY");

            UUID offer = offer(order, tracking.rider);
            tracking.ping(tracking.rider, 12.94);
            accept(offer);
            tracker.refresh();
            JsonNode accepted = stream.next("location");
            assertThat(accepted.path("status").asString()).isEqualTo("READY");
            assertThat(accepted.path("rider_location").path("lat").asDouble()).isEqualTo(12.94);

            tracking.change(tracking.rider, order, "PICKED_UP");
            tracker.refresh();
            stream.expectStatus("PICKED_UP");
            int before = secondsAfterPing(stream, 12.93);
            assertThat(secondsAfterPing(stream, 12.92)).isLessThan(before);

            tracking.change(tracking.rider, order, "DELIVERED");
            tracker.refresh();
            stream.expectStatus("DELIVERED");
            stream.expectEnd();
        }
        // The end of a stream passes the security filters once more.
        assertThat(output).doesNotContain("ERROR").doesNotContain("AccessDenied");
    }

    private int secondsAfterPing(TestStream stream, double lat) throws InterruptedException {
        tracking.ping(tracking.rider, lat);
        tracker.refresh();
        return stream.next("location").path("eta").path("seconds").asInt();
    }

    @Test
    void aRiderWhoHasOnlyBeenAskedStaysHidden() throws Exception {
        UUID order = tracking.order(ACCEPTED);
        tracking.change(tracking.orders.restaurant, order, "READY");
        offer(order, tracking.rider);
        tracking.ping(tracking.rider, 12.94);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            JsonNode state = stream.next("status");

            assertThat(state.path("rider_location").isNull()).isTrue();
            assertThat(state.path("eta").path("uncertain").asBoolean()).isTrue();
        }
    }

    @Test
    void thePingOfAnotherRiderSendsNothing() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        tracking.ping(tracking.rider, 12.94);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            stream.expectStatus("PICKED_UP");

            tracking.ping(users.createComplete(Role.RIDER), 12.93);
            tracker.refresh();

            stream.expectSilence();
        }
    }

    @Test
    void anOldPositionMakesTheArrivalUncertainUntilTheNextPing() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        tracking.ping(tracking.rider, 12.94);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            assertThat(uncertain(stream.next("status"))).isFalse();

            lastPingWas(59);
            tracker.refresh();
            assertThat(uncertain(stream.next("location"))).isFalse();
            lastPingWas(61);
            tracker.refresh();
            assertThat(uncertain(stream.next("location"))).isTrue();

            tracking.ping(tracking.rider, 12.94);
            tracker.refresh();
            assertThat(uncertain(stream.next("location"))).isFalse();
        }
    }

    /** As after a crash of the database, which empties the table of positions. */
    @Test
    void aMissingPositionLeavesARoughArrivalTime() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        jdbc.sql("DELETE FROM rider_locations WHERE rider_id = :id")
                .param("id", tracking.rider.id())
                .update();
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            JsonNode state = stream.next("status");

            assertThat(state.path("rider_location").isNull()).isTrue();
            assertThat(uncertain(state)).isTrue();
        }
    }

    /** The stream is open, but nothing has been read yet. */
    @Test
    void aChangeBeforeTheFirstRefreshIsNotLost() throws Exception {
        UUID order = tracking.order(ACCEPTED);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracking.change(tracking.orders.restaurant, order, "READY");
            tracker.refresh();

            stream.expectStatus("READY");
            stream.expectSilence();
        }
    }

    @Test
    void streamsOfOneOrderAndOfOthersDoNotMix() throws Exception {
        UUID order = tracking.order(ACCEPTED);
        UUID other = tracking.order(ACCEPTED);
        try (TestStream customer = tracking.watch(tracking.orders.customer, order);
                TestStream restaurant = tracking.watch(tracking.orders.restaurant, order);
                TestStream admin = tracking.watch(tracking.orders.admin, order);
                TestStream stranger = tracking.watch(tracking.orders.customer, other)) {
            tracker.refresh();
            for (TestStream stream : List.of(customer, restaurant, admin, stranger)) {
                stream.expectStatus("ACCEPTED");
            }

            tracking.change(tracking.orders.restaurant, order, "READY");
            tracker.refresh();

            for (TestStream stream : List.of(customer, restaurant, admin)) {
                stream.expectStatus("READY");
            }
            stranger.expectSilence();
        }
    }

    @Test
    void refusalsHaveTheErrorFormatAlsoForAStreamingClient() throws Exception {
        UUID order = tracking.order(PICKED_UP);

        expectRefusal(users.createComplete(Role.CUSTOMER), order, 404, "NOT_FOUND");
        expectRefusal(users.createComplete(Role.RESTAURANT), order, 404, "NOT_FOUND");
        expectRefusal(tracking.orders.admin, UUID.randomUUID(), 404, "NOT_FOUND");
        expectRefusal(tracking.rider, order, 403, "FORBIDDEN");
        expectRefusal(new User(UUID.randomUUID(), "broken"), order, 401, "UNAUTHENTICATED");
        assertThat(streams.all()).isEmpty();
    }

    private void expectRefusal(User caller, UUID order, int status, String code) throws Exception {
        try (TestStream stream = tracking.watch(caller, order)) {
            assertThat(stream.status()).isEqualTo(status);
            assertThat(new String(stream.response().body().readAllBytes(), StandardCharsets.UTF_8))
                    .contains("\"code\":\"" + code + "\"");
        }
    }

    @Test
    void aMalformedIdIsABadRequest() {
        client.get()
                .uri("/api/orders/42/track")
                .header("Authorization", "Bearer " + tracking.orders.customer.token())
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    /** The table is renamed for a moment, so that the query of the refresh really fails. */
    @Test
    void streamsSurviveAFailingDatabase(CapturedOutput output) throws Exception {
        UUID order = tracking.order(ACCEPTED);
        try (TestStream stream = tracking.watch(tracking.orders.customer, order)) {
            tracker.refresh();
            stream.expectStatus("ACCEPTED");

            jdbc.sql("ALTER TABLE order_events RENAME TO order_events_away").update();
            try {
                tracker.refresh();
                tracker.refresh();
            } finally {
                jdbc.sql("ALTER TABLE order_events_away RENAME TO order_events").update();
            }
            stream.expectSilence();
            tracking.change(tracking.orders.restaurant, order, "READY");
            tracker.refresh();

            stream.expectStatus("READY");
        }
        assertThat(output.toString().split("Tracking cannot read the orders", -1)).hasSize(2);
        assertThat(output).contains("Tracking works again");
    }

    @Test
    void aClientThatLeavesFreesItsPlace() throws Exception {
        UUID order = tracking.order(PICKED_UP);
        tracking.ping(tracking.rider, 12.94);
        TestStream stream = tracking.watch(tracking.orders.customer, order);
        tracker.refresh();
        stream.expectStatus("PICKED_UP");
        stream.close();

        // The first write after the end may still land in a buffer.
        Instant deadline = Instant.now().plusSeconds(5);
        while (!streams.all().isEmpty()) {
            assertThat(Instant.now()).as("the stream is still there").isBefore(deadline);
            tracking.ping(tracking.rider, 12.94);
            tracker.refresh();
            Thread.sleep(20);
        }
    }

    private static boolean uncertain(JsonNode state) {
        return state.path("eta").path("uncertain").asBoolean();
    }

    private void lastPingWas(int secondsAgo) {
        jdbc.sql(
                        """
                        UPDATE rider_locations
                        SET received_at = clock_timestamp() - make_interval(secs => :seconds)
                        WHERE rider_id = :id
                        """)
                .param("seconds", secondsAgo)
                .param("id", tracking.rider.id())
                .update();
    }

    private UUID offer(UUID order, User rider) {
        jdbc.sql("UPDATE riders SET load = 1 WHERE id = :id").param("id", rider.id()).update();
        return jdbc.sql(
                        """
                        INSERT INTO offers (order_id, rider_id, created_at, expires_at)
                        VALUES (:order, :rider, now(), now() + interval '30 seconds') RETURNING id
                        """)
                .param("order", order)
                .param("rider", rider.id())
                .query(UUID.class)
                .single();
    }

    private void accept(UUID offer) {
        client.post()
                .uri("/api/riders/{rider}/offers/{offer}/accept", tracking.rider.id(), offer)
                .header("Authorization", "Bearer " + tracking.rider.token())
                .exchange()
                .expectStatus()
                .isOk();
    }
}
