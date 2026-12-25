package com.indiaai.tomato.payments;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PaymentRepository {

    record Payment(String eventId, UUID orderId, BigDecimal amount, String signature) {}

    /** The other two values compare the payment with the stored event, if there was one. */
    record Insertion(boolean created, boolean sameOrder, boolean sameSignature) {}

    private final JdbcClient jdbc;

    PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Reliable only while the order is locked. */
    boolean isPaid(UUID orderId) {
        return jdbc.sql(
                        """
                        SELECT EXISTS (SELECT FROM payment_events
                                       WHERE order_id = :orderId AND result IN ('ACCEPTED', 'REFUND_DUE'))
                        """)
                .param("orderId", orderId)
                .query(Boolean.class)
                .single();
    }

    Optional<Instant> findPaidAt(UUID orderId) {
        return jdbc.sql(
                        """
                        SELECT received_at FROM payment_events
                        WHERE order_id = :orderId AND result IN ('ACCEPTED', 'REFUND_DUE')
                        """)
                .param("orderId", orderId)
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    /** Waits when another transaction is just inserting an event with the same ID. */
    Insertion insertOrFind(Payment payment, PaymentResult result) {
        return jdbc.sql(
                        """
                        INSERT INTO payment_events (event_id, order_id, amount, result, signature)
                        VALUES (:eventId, :orderId, :amount, :result, :signature)
                        ON CONFLICT (event_id) DO SELECT
                        RETURNING old.event_id IS NULL AS created,
                                  order_id = :orderId AS same_order,
                                  signature = :signature AS same_signature
                        """)
                .param("eventId", payment.eventId())
                .param("orderId", payment.orderId())
                .param("amount", payment.amount())
                .param("result", result.name())
                .param("signature", payment.signature())
                .query((row, _) ->
                        new Insertion(
                                row.getBoolean("created"),
                                row.getBoolean("same_order"),
                                row.getBoolean("same_signature")))
                .single();
    }
}
