package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.GeoPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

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

    /** Creates riders without a password in one statement. */
    public List<UUID> insertRiders(int count, int capacity) {
        return jdbc.sql(
                        """
                        WITH created AS (
                            INSERT INTO accounts (role) SELECT 'RIDER' FROM generate_series(1, :count) RETURNING id
                        )
                        INSERT INTO riders (id, capacity) SELECT id, :capacity FROM created RETURNING id
                        """)
                .param("count", count)
                .param("capacity", capacity)
                .query(UUID.class)
                .list();
    }

    /** Creates one restaurant without a password per position, in one statement. */
    public List<UUID> insertRestaurants(List<GeoPoint> positions) {
        return insertAtPositions(
                """
                WITH wanted AS (
                    SELECT uuidv7() AS id, lat, lng
                    FROM unnest(CAST(:lats AS float8[]), CAST(:lngs AS float8[])) AS position (lat, lng)
                ), created AS (
                    INSERT INTO accounts (id, role) SELECT id, 'RESTAURANT' FROM wanted
                )
                INSERT INTO restaurants (id, lat, lng) SELECT id, lat, lng FROM wanted RETURNING id
                """,
                positions);
    }

    /** Creates one customer without a password per position, in one statement. */
    public List<UUID> insertCustomers(List<GeoPoint> positions) {
        return insertAtPositions(
                """
                WITH wanted AS (
                    SELECT uuidv7() AS id, lat, lng
                    FROM unnest(CAST(:lats AS float8[]), CAST(:lngs AS float8[])) AS position (lat, lng)
                ), created AS (
                    INSERT INTO accounts (id, role) SELECT id, 'CUSTOMER' FROM wanted
                )
                INSERT INTO customers (id, lat, lng) SELECT id, lat, lng FROM wanted RETURNING id
                """,
                positions);
    }

    private List<UUID> insertAtPositions(String sql, List<GeoPoint> positions) {
        return jdbc.sql(sql)
                .param("lats", positions.stream().mapToDouble(GeoPoint::lat).toArray())
                .param("lngs", positions.stream().mapToDouble(GeoPoint::lng).toArray())
                .query(UUID.class)
                .list();
    }
}
