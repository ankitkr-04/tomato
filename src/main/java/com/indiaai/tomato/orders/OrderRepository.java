package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.GeoPoint;
import com.indiaai.tomato.orders.OrderAssignments.CollectedOrder;
import com.indiaai.tomato.orders.OrderAssignments.WaitingRestaurant;
import com.indiaai.tomato.orders.OrderQuestions.RecentOrder;
import com.indiaai.tomato.orders.OrderTracking.CarriedOrder;
import com.indiaai.tomato.orders.OrderTracking.Progress;
import com.indiaai.tomato.orders.OrderTracking.StatusEvent;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OrderRepository {

    record NewOrder(
            UUID customerId,
            UUID restaurantId,
            BigDecimal total,
            GeoPoint location,
            String idempotencyKey,
            String requestJson) {}

    record Pickup(
            OrderStatus status,
            UUID riderIdOrNull,
            UUID restaurantId,
            GeoPoint restaurant,
            GeoPoint customer) {}

    /** {@code created} is false when the key already had an order, which is then returned. */
    record Insertion(Order order, boolean created, boolean sameRequest) {}

    // Subqueries instead of a join, because INSERT and UPDATE return the same columns.
    private static final String COLUMNS =
            " id, status, total, customer_id, restaurant_id, rider_id, lat, lng, reason, refund_due,"
                    + " created_at, updated_at,"
                    + " (SELECT lat FROM restaurants WHERE id = orders.restaurant_id) AS restaurant_lat,"
                    + " (SELECT lng FROM restaurants WHERE id = orders.restaurant_id) AS restaurant_lng ";

    // An account has one role, so its ID can match only the column of that role. A rider also sees
    // an order while it is offered to them.
    private static final String VISIBLE =
            """
             (:isAdmin OR :callerId IN (customer_id, restaurant_id, rider_id) OR EXISTS (
                SELECT FROM offers
                WHERE offers.order_id = orders.id AND offers.rider_id = :callerId
                  AND offers.status = 'PENDING' AND offers.expires_at > statement_timestamp()))
            """;

    private final JdbcClient jdbc;

    OrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean restaurantExists(UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM restaurants WHERE id = :id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    Optional<GeoPoint> customerPosition(UUID id) {
        return jdbc.sql("SELECT lat, lng FROM customers WHERE id = :id AND lat IS NOT NULL")
                .param("id", id)
                .query(GeoPoint.class)
                .optional();
    }

    /** Waits when another transaction is just inserting an order with the same key. */
    Insertion insertOrFind(NewOrder order) {
        return jdbc.sql(
                        "INSERT INTO orders (customer_id, restaurant_id, total, lat, lng, idempotency_key, request)"
                                + " VALUES (:customerId, :restaurantId, :total, :lat, :lng, :key, CAST(:request AS jsonb))"
                                + " ON CONFLICT (customer_id, idempotency_key) DO SELECT"
                                + " RETURNING"
                                + COLUMNS
                                + ", old.id IS NULL AS created, request = CAST(:request AS jsonb) AS same_request")
                .param("customerId", order.customerId())
                .param("restaurantId", order.restaurantId())
                .param("total", order.total())
                .param("lat", order.location().lat())
                .param("lng", order.location().lng())
                .param("key", order.idempotencyKey())
                .param("request", order.requestJson())
                .query((row, _) ->
                        new Insertion(
                                toOrder(row),
                                row.getBoolean("created"),
                                row.getBoolean("same_request")))
                .single();
    }

    Optional<Order> findVisible(UUID id, Caller caller) {
        return selectVisible(id, caller, "");
    }

    /**
     * Locks the order until the transaction ends. Take this lock before one on an offer or rider.
     */
    Optional<Order> lockVisible(UUID id, Caller caller) {
        return selectVisible(id, caller, "FOR NO KEY UPDATE");
    }

    /** Status and events in one statement, so they always fit together. */
    List<Progress> findProgress(Collection<UUID> ids) {
        return jdbc.sql(
                        """
                        SELECT orders.id, orders.status, orders.rider_id, orders.lat, orders.lng,
                               restaurants.lat AS restaurant_lat, restaurants.lng AS restaurant_lng,
                               events.accepted_at, events.numbers, events.statuses, events.times,
                               statement_timestamp() AS read_at
                        FROM orders
                        JOIN restaurants ON restaurants.id = orders.restaurant_id
                        CROSS JOIN LATERAL (
                            SELECT coalesce(array_agg(number ORDER BY number), '{}') AS numbers,
                                   coalesce(array_agg(to_status ORDER BY number), '{}') AS statuses,
                                   coalesce(array_agg(created_at ORDER BY number), '{}') AS times,
                                   max(created_at) FILTER (WHERE to_status = 'ACCEPTED') AS accepted_at
                            FROM order_events
                            WHERE order_id = orders.id
                        ) AS events
                        WHERE orders.id = ANY (CAST(:ids AS uuid[]))
                        """)
                .param("ids", toArray(ids))
                .query((row, _) ->
                        new Progress(
                                row.getObject("id", UUID.class),
                                OrderStatus.valueOf(row.getString("status")),
                                row.getObject("rider_id", UUID.class),
                                restaurantOf(row),
                                customerOf(row),
                                instantOrNull(row, "accepted_at"),
                                toEvents(row),
                                instantOrNull(row, "read_at")))
                .list();
    }

    /** An unfinished order comes before a finished one, then the newest. */
    Optional<UUID> findNewest(UUID customerId) {
        return jdbc.sql(
                        """
                        SELECT id FROM orders WHERE customer_id = :customerId
                        ORDER BY status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP') DESC, id DESC
                        LIMIT 1
                        """)
                .param("customerId", customerId)
                .query(UUID.class)
                .optional();
    }

    int countOtherUnfinished(UUID customerId, UUID exceptId) {
        return jdbc.sql(
                        """
                        SELECT count(*) FROM orders
                        WHERE customer_id = :customerId AND id <> :exceptId
                          AND status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP')
                        """)
                .param("customerId", customerId)
                .param("exceptId", exceptId)
                .query(Integer.class)
                .single();
    }

    List<RecentOrder> findRecent(UUID customerId, int limit) {
        return jdbc.sql(
                        """
                        SELECT status, total, created_at FROM orders WHERE customer_id = :customerId
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("customerId", customerId)
                .param("limit", limit)
                .query((row, _) ->
                        new RecentOrder(
                                OrderStatus.valueOf(row.getString("status")),
                                row.getBigDecimal("total"),
                                instantOrNull(row, "created_at")))
                .list();
    }

    /** Oldest first: the IDs grow with time. */
    List<UUID> findUnfinished(int limit) {
        return jdbc.sql(
                        """
                        SELECT id FROM orders
                        WHERE status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP')
                        ORDER BY id LIMIT :limit
                        """)
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    /** For changes made by the system, which has no caller. */
    Optional<Order> lock(UUID id) {
        return jdbc.sql("SELECT" + COLUMNS + "FROM orders WHERE id = :id FOR NO KEY UPDATE")
                .param("id", id)
                .query((row, _) -> toOrder(row))
                .optional();
    }

    /** For dispatch, which also needs the way to the restaurant. */
    Optional<Pickup> lockForDispatch(UUID id) {
        return jdbc.sql(
                        """
                        SELECT orders.status, orders.rider_id, orders.restaurant_id,
                               orders.lat, orders.lng,
                               restaurants.lat AS restaurant_lat, restaurants.lng AS restaurant_lng
                        FROM orders JOIN restaurants ON restaurants.id = orders.restaurant_id
                        WHERE orders.id = :id
                        FOR NO KEY UPDATE OF orders
                        """)
                .param("id", id)
                .query((row, _) ->
                        new Pickup(
                                OrderStatus.valueOf(row.getString("status")),
                                row.getObject("rider_id", UUID.class),
                                row.getObject("restaurant_id", UUID.class),
                                restaurantOf(row),
                                customerOf(row)))
                .optional();
    }

    List<CollectedOrder> findCollected(UUID restaurantId) {
        return jdbc.sql(
                        """
                        SELECT id, rider_id, lat, lng FROM orders
                        WHERE restaurant_id = :restaurantId AND status = 'READY' AND rider_id IS NOT NULL
                        """)
                .param("restaurantId", restaurantId)
                .query((row, _) ->
                        new CollectedOrder(
                                row.getObject("id", UUID.class),
                                row.getObject("rider_id", UUID.class),
                                customerOf(row)))
                .list();
    }

    List<WaitingRestaurant> countWaiting(Collection<UUID> ids) {
        return jdbc.sql(
                        """
                        SELECT restaurants.id, restaurants.lat, restaurants.lng, count(*) AS orders
                        FROM orders JOIN restaurants ON restaurants.id = orders.restaurant_id
                        WHERE orders.id = ANY (CAST(:ids AS uuid[]))
                          AND orders.status = 'READY' AND orders.rider_id IS NULL
                        GROUP BY restaurants.id
                        ORDER BY orders DESC, restaurants.id
                        """)
                .param("ids", toArray(ids))
                .query((row, _) ->
                        new WaitingRestaurant(
                                row.getObject("id", UUID.class),
                                new GeoPoint(row.getDouble("lat"), row.getDouble("lng")),
                                row.getInt("orders")))
                .list();
    }

    /** All that these riders have accepted and not finished. */
    Map<UUID, List<CarriedOrder>> findCarried(Collection<UUID> riderIds) {
        Map<UUID, List<CarriedOrder>> byRider = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT orders.id, orders.status, orders.rider_id, orders.lat, orders.lng,
                               restaurants.lat AS restaurant_lat, restaurants.lng AS restaurant_lng
                        FROM orders JOIN restaurants ON restaurants.id = orders.restaurant_id
                        WHERE orders.rider_id = ANY (CAST(:riderIds AS uuid[]))
                          AND orders.status IN ('READY', 'PICKED_UP')
                        """)
                .param("riderIds", toArray(riderIds))
                .query(row -> {
                    byRider.computeIfAbsent(
                                    row.getObject("rider_id", UUID.class), _ -> new ArrayList<>())
                            .add(
                                    new CarriedOrder(
                                            row.getObject("id", UUID.class),
                                            OrderStatus.valueOf(row.getString("status")),
                                            restaurantOf(row),
                                            customerOf(row)));
                });
        return byRider;
    }

    /** The number of changed orders: 0 when it is not waiting for a rider. */
    int assignRider(UUID id, UUID riderId) {
        return jdbc.sql(
                        """
                        UPDATE orders SET rider_id = :riderId, updated_at = clock_timestamp()
                        WHERE id = :id AND status = 'READY' AND rider_id IS NULL
                        """)
                .param("id", id)
                .param("riderId", riderId)
                .update();
    }

    private Optional<Order> selectVisible(UUID id, Caller caller, String lock) {
        return jdbc.sql("SELECT" + COLUMNS + "FROM orders WHERE id = :id AND" + VISIBLE + lock)
                .param("id", id)
                .param("isAdmin", caller.role() == Role.ADMIN)
                .param("callerId", caller.id())
                .query((row, _) -> toOrder(row))
                .optional();
    }

    /** Fails when the order no longer has the status that the decision was based on. */
    Order updateStatus(
            UUID id, OrderStatus from, OrderStatus to, EndReason reasonOrNull, boolean refundDue) {
        return jdbc.sql(
                        // The transaction may have waited for the lock, so now() could lie before
                        // the previous change.
                        """
                        UPDATE orders
                        SET status = :to, reason = :reason, refund_due = :refundDue, updated_at = clock_timestamp()
                        WHERE id = :id AND status = :from
                        RETURNING\
                        """
                                + COLUMNS)
                .param("id", id)
                .param("from", from.name())
                .param("to", to.name())
                .param("reason", reasonOrNull == null ? null : reasonOrNull.name())
                .param("refundDue", refundDue)
                .query((row, _) -> toOrder(row))
                .single();
    }

    /**
     * Cancels the oldest unpaid orders with their events and returns how many. An order that a
     * payment or a cancellation holds at this moment is left out, and seen again the next time.
     */
    int cancelUnpaid(Duration waitedFor, int limit) {
        return jdbc.sql(
                        """
                        WITH due AS MATERIALIZED (
                            SELECT id FROM orders
                            WHERE status = 'PLACED' AND created_at < now() - make_interval(secs => :seconds)
                            ORDER BY created_at
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED
                        ), cancelled AS (
                            UPDATE orders
                            SET status = 'CANCELLED', reason = 'NOT_PAID', updated_at = clock_timestamp()
                            FROM due WHERE orders.id = due.id
                            RETURNING orders.id
                        )
                        INSERT INTO order_events (order_id, from_status, to_status)
                        SELECT id, 'PLACED', 'CANCELLED' FROM cancelled
                        """)
                .param("seconds", waitedFor.toMillis() / 1000.0)
                .param("limit", limit)
                .update();
    }

    void markRefundDue(UUID id) {
        jdbc.sql(
                        """
                        UPDATE orders SET refund_due = true, updated_at = clock_timestamp()
                        WHERE id = :id AND status = 'CANCELLED'
                        """)
                .param("id", id)
                .update();
    }

    void insertEvent(UUID orderId, OrderStatus fromOrNull, OrderStatus to, UUID actorOrNull) {
        jdbc.sql(
                        """
                        INSERT INTO order_events (order_id, from_status, to_status, actor_id)
                        VALUES (:orderId, :from, :to, :actor)
                        """)
                .param("orderId", orderId)
                .param("from", fromOrNull == null ? null : fromOrNull.name())
                .param("to", to.name())
                .param("actor", actorOrNull)
                .update();
    }

    private static List<StatusEvent> toEvents(ResultSet row) throws SQLException {
        Long[] numbers = (Long[]) row.getArray("numbers").getArray();
        String[] statuses = (String[]) row.getArray("statuses").getArray();
        Timestamp[] times = (Timestamp[]) row.getArray("times").getArray();
        List<StatusEvent> events = new ArrayList<>();
        for (int i = 0; i < numbers.length; i++) {
            events.add(
                    new StatusEvent(
                            numbers[i], OrderStatus.valueOf(statuses[i]), times[i].toInstant()));
        }
        return List.copyOf(events);
    }

    private static String[] toArray(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).toArray(String[]::new);
    }

    private static GeoPoint restaurantOf(ResultSet row) throws SQLException {
        return new GeoPoint(row.getDouble("restaurant_lat"), row.getDouble("restaurant_lng"));
    }

    private static GeoPoint customerOf(ResultSet row) throws SQLException {
        return new GeoPoint(row.getDouble("lat"), row.getDouble("lng"));
    }

    private static Instant instantOrNull(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static Order toOrder(ResultSet row) throws SQLException {
        String reason = row.getString("reason");
        return new Order(
                row.getObject("id", UUID.class),
                OrderStatus.valueOf(row.getString("status")),
                row.getBigDecimal("total"),
                row.getObject("customer_id", UUID.class),
                row.getObject("restaurant_id", UUID.class),
                restaurantOf(row),
                row.getObject("rider_id", UUID.class),
                customerOf(row),
                reason == null ? null : EndReason.valueOf(reason),
                row.getBoolean("refund_due"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
