package com.indiaai.tomato.testing;

import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestDatabase {

    /**
     * One server for all application contexts of a test process. Only its files live in memory; the
     * settings that decide when a commit is visible and durable stay at their defaults.
     */
    @SuppressWarnings("resource")
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:19").withTmpFs(Map.of("/var/lib/postgresql", "rw"));

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return POSTGRES;
    }
}
