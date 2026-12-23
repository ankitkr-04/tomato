package com.indiaai.tomato.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.BrokenTable;
import com.indiaai.tomato.support.TestUsers;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@ApiTest
class UserCreationTests {

    @Autowired private RestTestClient client;
    @Autowired private TestUsers users;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;

    private String adminToken;

    @BeforeEach
    void createAdmin() {
        adminToken = users.create(Role.ADMIN).token();
    }

    @Test
    void createdUserCanLogIn() {
        create(
                        "'username': 'Rider.One', 'password': 'twelve bytes', 'role': 'RIDER', 'capacity': 3")
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.username")
                .isEqualTo("rider.one")
                .jsonPath("$.role")
                .isEqualTo("RIDER");

        client.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(json("'username': 'rider.one', 'password': 'twelve bytes'"))
                .exchange()
                .expectStatus()
                .isOk();
        assertThat(
                        jdbc.sql(
                                        "SELECT capacity FROM riders JOIN accounts USING (id) WHERE username = 'rider.one'")
                                .query(Integer.class)
                                .single())
                .isEqualTo(3);
    }

    @Test
    void storesTheRowThatBelongsToTheRole() {
        create("'username': 'plain.rider', 'password': 'twelve bytes', 'role': 'RIDER'")
                .expectStatus()
                .isCreated();
        create(
                        "'username': 'kitchen', 'password': 'twelve bytes', 'role': 'RESTAURANT',"
                                + " 'location': {'lat': 12.9, 'lng': 77.6}")
                .expectStatus()
                .isCreated();
        create(
                        "'username': 'eater', 'password': 'twelve bytes', 'role': 'CUSTOMER', 'unknown_field': 1")
                .expectStatus()
                .isCreated();

        assertThat(rowsFor("riders", "plain.rider")).isEqualTo(1);
        assertThat(rowsFor("restaurants", "kitchen")).isEqualTo(1);
        assertThat(rowsFor("customers", "eater")).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "username | 'username': 'ab', 'password': 'twelve bytes', 'role': 'CUSTOMER'",
                "username | 'username': 'has space', 'password': 'twelve bytes', 'role': 'CUSTOMER'",
                "username | 'password': 'twelve bytes', 'role': 'CUSTOMER'",
                "password | 'username': 'valid', 'password': 'elevenbytes', 'role': 'CUSTOMER'",
                "password | 'username': 'valid', 'role': 'CUSTOMER'",
                "role | 'username': 'valid', 'password': 'twelve bytes'",
                "role | 'username': 'valid', 'password': 'twelve bytes', 'role': 'ADMIN'",
                "capacity | 'username': 'valid', 'password': 'twelve bytes', 'role': 'RIDER', 'capacity': 0",
                "capacity | 'username': 'valid', 'password': 'twelve bytes', 'role': 'RIDER', 'capacity': 11",
                "capacity | 'username': 'valid', 'password': 'twelve bytes', 'role': 'CUSTOMER', 'capacity': 2",
                "location | 'username': 'valid', 'password': 'twelve bytes', 'role': 'RESTAURANT'",
                "location | 'username': 'valid', 'password': 'twelve bytes', 'role': 'RIDER', 'location': {'lat': 1, 'lng': 1}",
                "location.lat | 'username': 'valid', 'password': 'twelve bytes', 'role': 'CUSTOMER', 'location': {'lat': 90.0001, 'lng': 1}",
                "location.lat | 'username': 'valid', 'password': 'twelve bytes', 'role': 'CUSTOMER', 'location': {'lat': 'NaN', 'lng': 1}",
                "location.lng | 'username': 'valid', 'password': 'twelve bytes', 'role': 'CUSTOMER', 'location': {'lat': 1, 'lng': -180.0001}",
                "location.lng | 'username': 'valid', 'password': 'twelve bytes', 'role': 'CUSTOMER', 'location': {'lat': 1}"
            })
    void namesTheFieldThatBreaksARule(String field, String body) {
        create(body)
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field")
                .isEqualTo(field);
    }

    @Test
    void passwordLimitCountsBytes() {
        String fourBytes = "\uD83C\uDF45";
        create(
                        "'username': 'max.bytes', 'role': 'CUSTOMER', 'password': '"
                                + fourBytes.repeat(32)
                                + "'")
                .expectStatus()
                .isCreated();
        create(
                        "'username': 'over.bytes', 'role': 'CUSTOMER', 'password': '"
                                + fourBytes.repeat(32)
                                + "x'")
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void refusesAFractionalCapacity() {
        create("'username': 'valid', 'password': 'twelve bytes', 'role': 'RIDER', 'capacity': 2.5")
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void sameUsernameAtTheSameMomentCreatesOneAccount() throws Exception {
        try (Connection other = dataSource.getConnection();
                Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.executeUpdate(
                    "INSERT INTO accounts (role, username, password_hash) VALUES ('CUSTOMER', 'contested', 'x')");

            CompletableFuture<Integer> request =
                    CompletableFuture.supplyAsync(() ->
                            create(
                                            "'username': 'contested', 'password': 'twelve bytes', 'role': 'CUSTOMER'")
                                    .returnResult()
                                    .getStatus()
                                    .value());
            waitUntilAnInsertIsBlocked();
            other.commit();
            other.setAutoCommit(true);

            assertThat(request.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(accountsNamed("contested")).isEqualTo(1);
    }

    @Test
    void failureHalfwayLeavesNoAccountAndRevealsNothing() {
        try (BrokenTable _ = new BrokenTable(jdbc, "riders")) {
            String body =
                    create("'username': 'halfway', 'password': 'twelve bytes', 'role': 'RIDER'")
                            .expectStatus()
                            .isEqualTo(500)
                            .expectBody(String.class)
                            .returnResult()
                            .getResponseBody();
            assertThat(body)
                    .contains("INTERNAL_ERROR")
                    .doesNotContain("planted", "SQL", "Exception", "riders");
        }
        assertThat(accountsNamed("halfway")).isZero();
    }

    private void waitUntilAnInsertIsBlocked() throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (jdbc.sql(
                                """
                                SELECT count(*) FROM pg_stat_activity
                                WHERE wait_event_type = 'Lock' AND query LIKE 'INSERT INTO accounts%'
                                """)
                        .query(Integer.class)
                        .single()
                == 0) {
            assertThat(Instant.now()).as("the request never waited").isBefore(deadline);
            Thread.sleep(10);
        }
    }

    private int accountsNamed(String username) {
        return jdbc.sql("SELECT count(*) FROM accounts WHERE username = :username")
                .param("username", username)
                .query(Integer.class)
                .single();
    }

    private int rowsFor(String table, String username) {
        return jdbc.sql(
                        "SELECT count(*) FROM "
                                + table
                                + " JOIN accounts USING (id) WHERE username = :username")
                .param("username", username)
                .query(Integer.class)
                .single();
    }

    private RestTestClient.ResponseSpec create(String fields) {
        return client.post()
                .uri("/api/users")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(json(fields))
                .exchange();
    }

    private static String json(String fields) {
        return "{" + fields.replace('\'', '"') + "}";
    }
}
