package com.indiaai.tomato.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.testing.ApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@ApiTest
class AdminBootstrapTests {

    @Autowired private AdminBootstrap bootstrap;
    @Autowired private JdbcClient jdbc;

    @Test
    void aSecondStartKeepsTheExistingAdmin() {
        String before = adminHash();

        bootstrap.run(null);

        assertThat(adminHash()).isEqualTo(before).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");
    }

    private String adminHash() {
        return jdbc.sql(
                        "SELECT password_hash FROM accounts WHERE username = :username AND role = 'ADMIN'")
                .param("username", ApiTest.ADMIN)
                .query(String.class)
                .single();
    }
}
