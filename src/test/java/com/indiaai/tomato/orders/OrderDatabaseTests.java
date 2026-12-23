package com.indiaai.tomato.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.support.ApiTest;
import com.indiaai.tomato.support.TestUsers;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** What PostgreSQL refuses even when the application is wrong. */
@ApiTest
class OrderDatabaseTests {

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;

    private TestOrders orders;

    @BeforeEach
    void createUsers() {
        orders = new TestOrders(client, jdbc, users);
    }

    @Test
    void refusesEveryIllegalChangeAndKnowsTheSamePairsAsJava() {
        Set<String> legalInJava = new TreeSet<>();
        Set<String> accepted = new TreeSet<>();
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                if (from == to) {
                    continue;
                }
                String pair = from + ">" + to;
                if (OrderTransitions.isLegal(from, to)) {
                    legalInJava.add(pair);
                }
                UUID order = orders.orderWith(from);
                try {
                    // Keeps every other constraint satisfied, so that only the pair decides.
                    jdbc.sql(
                                    """
                                    UPDATE orders SET status = :to, rider_id = :rider,
                                        reason = CASE WHEN :to IN ('CANCELLED', 'DELIVERY_FAILED') THEN 'OTHER' END
                                    WHERE id = :id
                                    """)
                            .param("to", to.name())
                            .param("rider", orders.rider.id())
                            .param("id", order)
                            .update();
                    accepted.add(pair);
                } catch (DataIntegrityViolationException refused) {
                    assertThat(refused).hasMessageContaining("illegal order status change");
                }
            }
        }
        assertThat(accepted)
                .isEqualTo(legalInJava)
                .containsExactlyInAnyOrder(
                        "PLACED>ACCEPTED",
                        "ACCEPTED>READY",
                        "READY>PICKED_UP",
                        "PICKED_UP>DELIVERED",
                        "PICKED_UP>DELIVERY_FAILED",
                        "PLACED>CANCELLED",
                        "ACCEPTED>CANCELLED",
                        "READY>CANCELLED");
    }

    @Test
    void refusesANewOrderThatIsNotPlaced() {
        assertThatThrownBy(() ->
                        jdbc.sql(
                                        """
                                        INSERT INTO orders (customer_id, restaurant_id, status, total, lat, lng, idempotency_key, request)
                                        VALUES (:customer, :restaurant, 'ACCEPTED', 1, 1, 1, 'key', '{}')
                                        """)
                                .param("customer", orders.customer.id())
                                .param("restaurant", orders.restaurant.id())
                                .update())
                .hasMessageContaining("a new order must be PLACED");
    }

    @Test
    void refusesAnIncompleteOrder() {
        UUID ready = orders.orderWith(OrderStatus.READY);
        expectRefusal(ready, "status = 'PICKED_UP', rider_id = NULL", "carried_by_a_rider");
        expectRefusal(ready, "status = 'CANCELLED'", "reason_for_an_early_end");
        expectRefusal(ready, "reason = 'OTHER'", "reason_for_an_early_end");
        expectRefusal(ready, "refund_due = true", "refund_only_after_an_early_end");
    }

    private void expectRefusal(UUID order, String change, String constraint) {
        assertThatThrownBy(() ->
                        jdbc.sql("UPDATE orders SET " + change + " WHERE id = :id")
                                .param("id", order)
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
