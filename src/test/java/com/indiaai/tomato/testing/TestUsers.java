package com.indiaai.tomato.testing;

import com.indiaai.tomato.auth.AccountRepository;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.auth.TokenService;
import com.indiaai.tomato.common.GeoPoint;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Users with a token, created without the cost of a password hash. */
@TestComponent
public class TestUsers {

    public record User(UUID id, String token) {}

    public static final GeoPoint POSITION = new GeoPoint(12.95, 77.61);

    private final JdbcClient jdbc;
    private final TokenService tokens;
    private final AccountRepository accounts;

    TestUsers(JdbcClient jdbc, TokenService tokens, AccountRepository accounts) {
        this.accounts = accounts;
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

    /** A user with the row that belongs to the role, as orders refer to it. */
    public User createComplete(Role role) {
        UUID id =
                switch (role) {
                    case CUSTOMER -> accounts.insertCustomers(List.of(POSITION)).getFirst();
                    case RESTAURANT -> accounts.insertRestaurants(List.of(POSITION)).getFirst();
                    case RIDER -> accounts.insertRiders(1, 2).getFirst();
                    case ADMIN -> create(role).id();
                };
        return new User(id, tokens.issue(id, role).value());
    }
}
