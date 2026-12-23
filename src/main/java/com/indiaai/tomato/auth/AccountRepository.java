package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.GeoPoint;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AccountRepository {

    record Credentials(UUID id, Role role, String passwordHash) {}

    private final JdbcClient jdbc;

    AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Credentials> findCredentials(String username) {
        return jdbc.sql("SELECT id, role, password_hash FROM accounts WHERE username = :username")
                .param("username", username)
                .query(Credentials.class)
                .optional();
    }

    /**
     * Empty when the username is taken, also by an account that is being created at the same
     * moment.
     */
    Optional<UUID> insertAccount(Role role, String username, String passwordHash) {
        return jdbc.sql(
                        """
                        INSERT INTO accounts (role, username, password_hash)
                        VALUES (:role, :username, :passwordHash)
                        ON CONFLICT (username) DO NOTHING
                        RETURNING id
                        """)
                .param("role", role.name())
                .param("username", username)
                .param("passwordHash", passwordHash)
                .query(UUID.class)
                .optional();
    }

    void insertRider(UUID id, int capacity) {
        jdbc.sql("INSERT INTO riders (id, capacity) VALUES (:id, :capacity)")
                .param("id", id)
                .param("capacity", capacity)
                .update();
    }

    void insertRestaurant(UUID id, GeoPoint position) {
        jdbc.sql("INSERT INTO restaurants (id, lat, lng) VALUES (:id, :lat, :lng)")
                .param("id", id)
                .param("lat", position.lat())
                .param("lng", position.lng())
                .update();
    }

    void insertCustomer(UUID id, GeoPoint positionOrNull) {
        jdbc.sql("INSERT INTO customers (id, lat, lng) VALUES (:id, :lat, :lng)")
                .param("id", id)
                .param("lat", positionOrNull == null ? null : positionOrNull.lat())
                .param("lng", positionOrNull == null ? null : positionOrNull.lng())
                .update();
    }
}
