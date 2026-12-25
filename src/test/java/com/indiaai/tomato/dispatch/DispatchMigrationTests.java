package com.indiaai.tomato.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.testing.ApiTest;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** A database that was in use before there was a dispatch. */
@ApiTest
class DispatchMigrationTests {

    @Autowired private PostgreSQLContainer postgres;
    @Autowired private JdbcClient jdbc;

    @Test
    void ordersThatAreAlreadyReadyGetAJob() {
        jdbc.sql("CREATE DATABASE before_dispatch").update();
        DriverManagerDataSource old =
                new DriverManagerDataSource(
                        postgres.getJdbcUrl()
                                .replace("/" + postgres.getDatabaseName(), "/before_dispatch"),
                        postgres.getUsername(),
                        postgres.getPassword());
        JdbcClient oldJdbc = JdbcClient.create(old);
        Flyway.configure().dataSource(old).target("4").load().migrate();
        UUID ready = order(oldJdbc, "ACCEPTED", "READY");
        order(oldJdbc, "ACCEPTED");

        Flyway.configure().dataSource(old).load().migrate();

        assertThat(oldJdbc.sql("SELECT order_id FROM dispatch_jobs").query(UUID.class).list())
                .containsExactly(ready);
    }

    private static UUID order(JdbcClient jdbc, String... path) {
        UUID id =
                jdbc.sql(
                                """
                                WITH people AS (
                                    INSERT INTO accounts (role) VALUES ('CUSTOMER'), ('RESTAURANT') RETURNING id, role
                                ), customer AS (
                                    INSERT INTO customers (id) SELECT id FROM people WHERE role = 'CUSTOMER' RETURNING id
                                ), restaurant AS (
                                    INSERT INTO restaurants (id, lat, lng)
                                    SELECT id, 12.9, 77.6 FROM people WHERE role = 'RESTAURANT' RETURNING id
                                )
                                INSERT INTO orders (customer_id, restaurant_id, total, lat, lng, idempotency_key, request)
                                SELECT customer.id, restaurant.id, 1, 12.9, 77.6, 'key', '{}' FROM customer, restaurant
                                RETURNING id
                                """)
                        .query(UUID.class)
                        .single();
        for (String status : path) {
            jdbc.sql("UPDATE orders SET status = :status WHERE id = :id")
                    .param("status", status)
                    .param("id", id)
                    .update();
        }
        return id;
    }
}
