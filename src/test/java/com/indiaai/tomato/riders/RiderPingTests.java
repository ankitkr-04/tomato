package com.indiaai.tomato.riders;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.BlockedStatement;
import com.indiaai.tomato.support.TestUsers;
import com.indiaai.tomato.support.TestUsers.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@ApiTest
class RiderPingTests {

    private static final String HERE = "'lat': 12.9716, 'lng': 77.5946";
    private static final String THERE = "'lat': 12.95, 'lng': 77.61";
    private static final String PING = "INSERT INTO rider_locations";

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private TestUsers users;

    private User rider;

    @BeforeEach
    void createRider() {
        rider = users.createComplete(Role.RIDER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "'lat': 12.9716, 'lng': 77.5946",
                "'location': {'lat': 12.9716, 'lng': 77.5946}",
                "'location': {'lat': 12.9716, 'lng': 77.5946}, 'lat': 1, 'lng': 2",
                "'lat': 12.9716, 'lng': 77.5946, 'speed': 31.5, 'battery': {'percent': 80}"
            })
    void storesThePositionHoweverItIsSent(String fields) {
        expectResult(fields, "STORED");

        assertThat(position()).isEqualTo("12.9716 77.5946");
    }

    @Test
    void theNextPingReplacesThePosition() {
        expectResult(HERE, "STORED");
        expectResult(THERE, "STORED");

        assertThat(rows()).isEqualTo(1);
        assertThat(position()).isEqualTo("12.95 77.61");
    }

    @ParameterizedTest
    @ValueSource(strings = {"'lat': 90, 'lng': 180", "'lat': -90, 'lng': -180"})
    void acceptsTheLimitsThemselves(String fields) {
        expectResult(fields, "STORED");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "'lat': 12.9716",
                "'lng': 77.5946",
                "'lat': null, 'lng': 77.5946",
                "'lat': 90.1, 'lng': 77.5946",
                "'lat': -90.1, 'lng': 77.5946",
                "'lat': 12.9716, 'lng': 180.1",
                "'lat': 12.9716, 'lng': -180.1",
                "'lat': 'NaN', 'lng': 77.5946",
                "'location': {'lat': 12.9716}, 'lat': 1, 'lng': 2",
                HERE + ", 'recorded_at': 'yesterday'",
                HERE + ", 'recorded_at': ''",
                HERE + ", 'recorded_at': '2026-12-24T19:00:00'",
                HERE + ", 'recorded_at': '+999999-01-01T00:00:00Z'",
                HERE + ", 'recorded_at': 1766583000"
            })
    void refusesAnInvalidPingAndStoresNothing(String fields) {
        expectRefusal(fields, "VALIDATION_FAILED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"'lat': 'north', 'lng': 77.5946", "'lat': 12.9716,", "'location': 5"})
    void refusesWhatItCannotRead(String fields) {
        expectRefusal(fields, "MALFORMED_REQUEST");
    }

    @Test
    void needsAToken() {
        ping(null, rider.id(), HERE).expectStatus().isUnauthorized();
        assertThat(rows()).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = Role.class,
            names = {"CUSTOMER", "RESTAURANT", "ADMIN"})
    void refusesEveryoneButTheRider(Role role) {
        ping(users.createComplete(role), rider.id(), HERE).expectStatus().isForbidden();
        assertThat(rows()).isZero();
    }

    @Test
    void anotherRiderAndAnUnknownIdGetTheSameAnswer() {
        User stranger = users.createComplete(Role.RIDER);

        String existing = refusalOf(stranger, rider.id());
        String unknown = refusalOf(stranger, UUID.randomUUID());

        assertThat(existing).isEqualTo(unknown).contains("FORBIDDEN");
        assertThat(rows()).isZero();
    }

    /** The offsets differ on purpose: the moment counts, not the text. */
    @ParameterizedTest(name = "{0} after {1}: {2}")
    @CsvSource({
        "2026-12-24T18:59:59+05:30, 2026-12-24T19:00:00+05:30, OUTDATED",
        "2026-12-24T13:29:59.999Z, 2026-12-24T19:00:00+05:30, OUTDATED",
        "2026-12-24T13:30:01Z, 2026-12-24T19:00:00+05:30, STORED",
        "2026-12-24T19:00:00+05:30, 2026-12-24T19:00:00+05:30, STORED",
        ", 2026-12-24T19:00:00+05:30, STORED",
        "2026-12-24T19:00:00+05:30, , STORED"
    })
    void theTimeOfThePhonePutsPingsInOrder(String second, String first, String expected) {
        expectResult(HERE + recordedAt(first), "STORED");

        expectResult(THERE + recordedAt(second), expected);

        assertThat(position())
                .isEqualTo(expected.equals("STORED") ? "12.95 77.61" : "12.9716 77.5946");
    }

    /** A phone whose clock was an hour ahead is back as soon as the rider would be offline. */
    @ParameterizedTest(name = "{0} seconds after the last ping: {1}")
    @CsvSource({"58, OUTDATED", "61, STORED"})
    void anOldPositionNoLongerRefusesAnEarlierTime(int seconds, String expected) {
        expectResult(HERE + recordedAt("2026-12-24T20:00:00+05:30"), "STORED");
        lastPingWas(seconds);

        expectResult(THERE + recordedAt("2026-12-24T19:00:00+05:30"), expected);
    }

    @Test
    void anOutdatedPingDoesNotKeepTheRiderOnline() {
        expectResult(HERE + recordedAt("2026-12-24T19:00:00+05:30"), "STORED");
        lastPingWas(30);

        expectResult(THERE + recordedAt("2026-12-24T18:00:00+05:30"), "OUTDATED");

        assertThat(
                        jdbc.sql(
                                        """
                                        SELECT received_at < clock_timestamp() - interval '29 seconds'
                                        FROM rider_locations WHERE rider_id = :id
                                        """)
                                .param("id", rider.id())
                                .query(Boolean.class)
                                .single())
                .isTrue();
    }

    /** Dispatch holds this lock while it gives the rider an order. */
    @Test
    void aPingDoesNotWaitForDispatch() throws Exception {
        try (Connection dispatch = dataSource.getConnection()) {
            lockRider(dispatch, "FOR NO KEY UPDATE");

            assertThat(pingLater(HERE).get(2, TimeUnit.SECONDS)).contains("STORED");
            assertThat(pingLater(THERE).get(2, TimeUnit.SECONDS)).contains("STORED");

            dispatch.commit();
            dispatch.setAutoCommit(true);
        }
        assertThat(position()).isEqualTo("12.95 77.61");
    }

    /**
     * The stronger lock on the rider stops the first ping after it has written its row, when
     * PostgreSQL checks the reference. The second ping then finds a row that is not committed yet
     * and has to wait for it.
     */
    @ParameterizedTest(name = "the second ping was recorded at {0}: {1}")
    @CsvSource({"19:00:05, STORED", "18:59:55, OUTDATED"})
    void twoFirstPingsAtTheSameMomentLeaveOneRow(String secondTime, String expected)
            throws Exception {
        try (Connection other = dataSource.getConnection()) {
            lockRider(other, "FOR UPDATE");

            CompletableFuture<String> first =
                    pingLater(HERE + recordedAt("2026-12-24T19:00:00+05:30"));
            BlockedStatement.await(jdbc, PING);
            CompletableFuture<String> second =
                    pingLater(THERE + recordedAt("2026-12-24T" + secondTime + "+05:30"));
            BlockedStatement.await(jdbc, PING, 2);
            other.commit();
            other.setAutoCommit(true);

            assertThat(first.get(10, TimeUnit.SECONDS)).contains("STORED");
            assertThat(second.get(10, TimeUnit.SECONDS)).contains(expected);
        }
        assertThat(rows()).isEqualTo(1);
        assertThat(position())
                .isEqualTo(expected.equals("STORED") ? "12.95 77.61" : "12.9716 77.5946");
    }

    private static String recordedAt(String timeOrNull) {
        return timeOrNull == null ? "" : ", 'recorded_at': '" + timeOrNull + "'";
    }

    private void lockRider(Connection connection, String lock) throws Exception {
        connection.setAutoCommit(false);
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT FROM riders WHERE id = ? " + lock)) {
            statement.setObject(1, rider.id());
            statement.execute();
        }
    }

    private void lastPingWas(int secondsAgo) {
        jdbc.sql(
                        """
                        UPDATE rider_locations
                        SET received_at = clock_timestamp() - make_interval(secs => :seconds)
                        WHERE rider_id = :id
                        """)
                .param("seconds", secondsAgo)
                .param("id", rider.id())
                .update();
    }

    private void expectResult(String fields, String result) {
        ping(rider, rider.id(), fields)
                .expectStatus()
                .isOk()
                .expectBody(Map.class)
                .isEqualTo(Map.of("result", result));
    }

    private void expectRefusal(String fields, String code) {
        ping(rider, rider.id(), fields)
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo(code);
        assertThat(rows()).isZero();
    }

    private String refusalOf(User caller, UUID riderId) {
        return ping(caller, riderId, HERE)
                .expectStatus()
                .isForbidden()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
    }

    private CompletableFuture<String> pingLater(String fields) {
        return CompletableFuture.supplyAsync(() ->
                ping(rider, rider.id(), fields)
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody());
    }

    private RestTestClient.ResponseSpec ping(User callerOrNull, UUID riderId, String fields) {
        RestTestClient.RequestBodySpec request =
                client.post().uri("/api/riders/" + riderId + "/location");
        if (callerOrNull != null) {
            request.header("Authorization", "Bearer " + callerOrNull.token());
        }
        return request.contentType(MediaType.APPLICATION_JSON)
                .body("{" + fields.replace('\'', '"') + "}")
                .exchange();
    }

    private String position() {
        return positions().getFirst();
    }

    private int rows() {
        return positions().size();
    }

    private List<String> positions() {
        return jdbc.sql("SELECT concat(lat, ' ', lng) FROM rider_locations WHERE rider_id = :id")
                .param("id", rider.id())
                .query(String.class)
                .list();
    }
}
