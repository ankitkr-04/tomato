package com.indiaai.tomato.support;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.auth.TokenService;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Users with a token, created without the cost of a password hash. */
@TestComponent
public class TestUsers {

    public record User(UUID id, String token) {}

    private final JdbcClient jdbc;
    private final TokenService tokens;

    TestUsers(JdbcClient jdbc, TokenService tokens) {
        this.jdbc = jdbc;
        this.tokens = tokens;
    }

    public User create(Role role) {
        UUID id =
                jdbc.sql("INSERT INTO accounts (role) VALUES (:role) RETURNING id")
                        .param("role", role.name())
                        .query(UUID.class)
                        .single();
        return new User(id, tokens.issue(id, role).value());
    }
}
