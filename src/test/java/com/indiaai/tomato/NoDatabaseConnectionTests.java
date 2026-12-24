package com.indiaai.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.TestUsers;
import com.indiaai.tomato.support.TestUsers.User;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

/** All connections are taken, as when the database hangs or is down. */
@ApiTest
class NoDatabaseConnectionTests {

    /** Well below the 30 seconds of the default, with room for a slow machine. */
    private static final Duration SOON = Duration.ofSeconds(10);

    @Autowired private RestTestClient client;
    @Autowired private TestUsers users;
    @Autowired private HikariDataSource pool;

    @Test
    void aRequestWithoutATransactionAnswersBusySoon() throws SQLException {
        User customer = users.create(Role.CUSTOMER);
        List<Connection> taken = takeAll();
        try {
            expectBusySoon(() -> read(customer));
        } finally {
            giveBack(taken);
        }
        read(customer).expectStatus().isNotFound();
    }

    @Test
    void aRequestWithATransactionAnswersBusySoon() throws SQLException {
        User customer = users.create(Role.CUSTOMER);
        List<Connection> taken = takeAll();
        try {
            expectBusySoon(() -> cancel(customer));
        } finally {
            giveBack(taken);
        }
        cancel(customer).expectStatus().isNotFound();
    }

    private ResponseSpec read(User customer) {
        return client.get()
                .uri("/api/orders/{id}", UUID.randomUUID())
                .headers(headers -> headers.setBearerAuth(customer.token()))
                .exchange();
    }

    private ResponseSpec cancel(User customer) {
        return client.post()
                .uri("/api/orders/{id}/status", UUID.randomUUID())
                .headers(headers -> headers.setBearerAuth(customer.token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\": \"CANCELLED\"}")
                .exchange();
    }

    private static void expectBusySoon(Supplier<ResponseSpec> request) {
        Instant start = Instant.now();
        request.get()
                .expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .valueEquals("Retry-After", "1")
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("BUSY");
        assertThat(Duration.between(start, Instant.now())).isLessThan(SOON);
    }

    private List<Connection> takeAll() throws SQLException {
        List<Connection> taken = new ArrayList<>();
        for (int i = 0; i < pool.getMaximumPoolSize(); i++) {
            taken.add(pool.getConnection());
        }
        return taken;
    }

    private static void giveBack(List<Connection> taken) throws SQLException {
        for (Connection connection : taken) {
            connection.close();
        }
    }
}
