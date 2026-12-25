package com.indiaai.tomato.payments;

import static com.indiaai.tomato.orders.TestOrders.statusOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.orders.OrderPayments;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.orders.TestOrders;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.BlockedStatement;
import com.indiaai.tomato.testing.Blocker;
import com.indiaai.tomato.testing.BrokenTable;
import com.indiaai.tomato.testing.TestUsers;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.json.JsonMapper;

@ApiTest
class PaymentTests {

    /** What the provider sent, so that a test can send exactly the same again. */
    private record Request(String signature, String body) {}

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private TestUsers users;
    @Autowired private DataSource dataSource;
    @Autowired private OrderPayments orderPayments;

    private TestOrders orders;
    private String event;

    @BeforeEach
    void createUsers() {
        orders = new TestOrders(client, jdbc, users);
        event = newEvent();
    }

    @Test
    void aPaymentAcceptsTheOrderAndTheRestaurantGoesOn() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertThat(answer(pay(event, order))).isEqualTo("200 ACCEPTED");

        assertThat(orders.status(order)).isEqualTo("ACCEPTED");
        assertThat(orders.events(order)).containsExactly("PLACED>ACCEPTED by system");
        assertThat(payments(order)).containsExactly(event + " 250.00 ACCEPTED");
        for (String status : List.of("ACCEPTED", "READY")) {
            assertThat(
                            statusOf(
                                    orders.changeStatus(
                                            orders.restaurant,
                                            order,
                                            "'status': '" + status + "'")))
                    .isEqualTo(200);
        }
    }

    @Test
    void forgedAndOldRequestsChangeNothing() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        String body = body(event, order, "250");
        long now = Instant.now().getEpochSecond();
        String good = sign(now, body, ApiTest.WEBHOOK_SECRET);

        for (Request request :
                List.of(
                        new Request(null, body),
                        new Request("t=" + now + ",v1=" + "0".repeat(64), body),
                        new Request(sign(now, body, "wrong secret"), body),
                        new Request(good, body + " "),
                        new Request(good, body.replace("250", "1")),
                        new Request(sign(now - 400, body, ApiTest.WEBHOOK_SECRET), body),
                        new Request(sign(now + 400, body, ApiTest.WEBHOOK_SECRET), body))) {
            assertThat(answer(request)).as(request.toString()).isEqualTo("401 INVALID_SIGNATURE");
        }
        // Without a signature even broken JSON is not looked at.
        assertThat(answer(new Request(null, "{"))).isEqualTo("401 INVALID_SIGNATURE");
        assertThat(answer(new Request(null, null))).isEqualTo("401 INVALID_SIGNATURE");
        assertUnpaid(order);
    }

    /** An application that signs the JSON it has read and written again would refuse this. */
    @Test
    void theReceivedBytesAreSignedNotTheirMeaning() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        String body =
                """
                { "data" : {"amount":2.5e2 ,\t"order_id": "%s", "note": "caf\\u00e9 \\/ é"},
                  "type":"payment\\u002esucceeded",  "id" : "%s", "more": [1, {}] }
                """
                        .formatted(order, event);
        assertThat(answer(signed(body))).isEqualTo("200 ACCEPTED");
    }

    @Test
    void theContentTypeDoesNotMatter() {
        for (MediaType type :
                new MediaType[] {null, MediaType.TEXT_PLAIN, MediaType.APPLICATION_OCTET_STREAM}) {
            UUID order = orders.orderWith(OrderStatus.PLACED);
            Request request = signed(body(newEvent(), order, "250"));
            assertThat(answer(send(request, type, null))).as("" + type).isEqualTo("200 ACCEPTED");
        }
    }

    @Test
    void aLoginTokenMakesNoDifference() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        Request forged = new Request(null, body(event, order, "250"));
        assertThat(answer(send(forged, MediaType.APPLICATION_JSON, orders.admin.token())))
                .isEqualTo("401 INVALID_SIGNATURE");
        Request genuine = signed(body(event, order, "250"));
        assertThat(answer(send(genuine, MediaType.APPLICATION_JSON, "expired-or-broken")))
                .isEqualTo("200 ACCEPTED");
    }

    @Test
    void aCopyIsRefusedAndARepeatSignedAnewIsNot() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        Request first = signed(body(event, order, "250"));
        assertThat(answer(first)).isEqualTo("200 ACCEPTED");
        assertThat(answer(first)).isEqualTo("409 EVENT_REPLAYED");
        assertThat(answer(signedLater(first.body()))).isEqualTo("200 DUPLICATE");

        assertThat(orders.events(order)).hasSize(1);
        assertThat(payments(order)).containsExactly(event + " 250.00 ACCEPTED");
    }

    @Test
    void anotherEventForAPaidOrderIsKeptWithoutEffect() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        String second = newEvent();
        assertThat(answer(pay(event, order))).isEqualTo("200 ACCEPTED");
        assertThat(answer(pay(second, order))).isEqualTo("200 ALREADY_PAID");
        assertThat(payments(order))
                .containsExactly(event + " 250.00 ACCEPTED", second + " 250.00 ALREADY_PAID");
        assertThat(orders.events(order)).hasSize(1);
    }

    @Test
    void anEventIdBelongsToOneOrder() {
        UUID paid = orders.orderWith(OrderStatus.PLACED);
        UUID other = orders.orderWith(OrderStatus.PLACED);
        assertThat(answer(pay(event, paid))).isEqualTo("200 ACCEPTED");
        assertThat(answer(pay(event, other))).isEqualTo("409 EVENT_ID_REUSED");
        assertUnpaid(other);
    }

    @Test
    void aPaymentForACancelledOrderIsMarkedForRefundOnce() {
        UUID order = orders.orderWith(OrderStatus.CANCELLED);
        assertThat(answer(pay(event, order))).isEqualTo("200 REFUND_DUE");
        orders.get(orders.customer, order)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("CANCELLED")
                .jsonPath("$.refund_due")
                .isEqualTo(true);
        assertThat(orders.events(order)).isEmpty();
        assertThat(answer(pay(newEvent(), order))).isEqualTo("200 ALREADY_PAID");
    }

    /** The customer who cancels a paid order bears the loss (ADR-0013). A late event keeps that. */
    @Test
    void aSecondEventDoesNotTurnACancellationIntoARefund() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertThat(answer(pay(event, order))).isEqualTo("200 ACCEPTED");
        assertThat(statusOf(orders.changeStatus(orders.customer, order, "'status': 'CANCELLED'")))
                .isEqualTo(200);
        assertThat(answer(pay(newEvent(), order))).isEqualTo("200 ALREADY_PAID");
        assertThat(refundDue(order)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"PLACED", "CANCELLED"},
            mode = EnumSource.Mode.EXCLUDE)
    void aLaterStatusNeverMovesBack(OrderStatus status) {
        UUID order = orders.orderWith(status);
        assertThat(answer(pay(event, order))).isEqualTo("200 ALREADY_PAID");
        assertThat(orders.status(order)).isEqualTo(status.name());
    }

    @Test
    void aRefusedEventIsNotStoredAndCanBeCorrected() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        for (String amount :
                List.of("249.99", "250.01", "250.001", "0", "-250", "25000", "1e400")) {
            assertThat(answer(signed(body(event, order, amount))))
                    .as(amount)
                    .isEqualTo("422 AMOUNT_MISMATCH");
        }
        assertThat(answer(pay(event, UUID.randomUUID()))).isEqualTo("404 NOT_FOUND");
        assertUnpaid(order);
        assertThat(answer(signed(body(event, order, "250.00")))).isEqualTo("200 ACCEPTED");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{                                                                | MALFORMED_REQUEST",
                "null                                                             | MALFORMED_REQUEST",
                "[]                                                               | MALFORMED_REQUEST",
                "{'id': 'e', 'type': 'payment.succeeded', 'data': 'text'}         | MALFORMED_REQUEST",
                "{'id': 'e', 'type': 'payment.succeeded', 'data': {'order_id': 'x', 'amount': 1}} | MALFORMED_REQUEST",
                "{'id': 'e', 'type': 'payment.succeeded', 'data': {'order_id': '019b4f0e-5a3c-7d10-8f52-1c2d3e4f5a6b', 'amount': 'much'}} | MALFORMED_REQUEST",
                "{}                                                               | VALIDATION_FAILED",
                "{'id': 'e'}                                                      | VALIDATION_FAILED",
                "{'type': 'payment.succeeded'}                                    | VALIDATION_FAILED",
                "{'id': '', 'type': 'payment.succeeded'}                          | VALIDATION_FAILED",
                "{'id': 'a\\u0000b', 'type': 'payment.succeeded'}                 | VALIDATION_FAILED",
                "{'id': 'e', 'type': 'payment.succeeded'}                         | VALIDATION_FAILED",
                "{'id': 'e', 'type': 'payment.succeeded', 'data': null}           | VALIDATION_FAILED",
                "{'id': 'e', 'type': 'payment.succeeded', 'data': {'amount': 1}}  | VALIDATION_FAILED",
                "{'id': 'e', 'type': 'payment.succeeded', 'data': {'order_id': '019b4f0e-5a3c-7d10-8f52-1c2d3e4f5a6b'}} | VALIDATION_FAILED"
            })
    void aGenuineButIncompleteEventIsRefused(String body, String code) {
        assertThat(answer(signed(body.replace('\'', '"')))).isEqualTo("400 " + code);
    }

    @Test
    void theEventIdHasAtMost200Characters() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        String longest = (event + "x".repeat(200)).substring(0, 200);
        assertThat(answer(pay(longest + "x", order))).isEqualTo("400 VALIDATION_FAILED");
        assertThat(answer(pay(longest, order))).isEqualTo("200 ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"'text'", "{'order_id': 7}", "null"})
    void otherTypesOfEventsAreIgnored(String data) {
        String body =
                "{'id': '%s', 'type': 'payment.failed', 'data': %s}"
                        .formatted(event, data)
                        .replace('\'', '"');
        assertThat(answer(signed(body))).isEqualTo("200 IGNORED");
        assertThat(count("SELECT count(*) FROM payment_events WHERE event_id = :value", event))
                .isZero();
    }

    /**
     * The first request stops at the event table of the order, which the test has locked, and keeps
     * its order locked. The second must wait for it and then sees what the first one did.
     */
    @ParameterizedTest(name = "copy: {0}")
    @CsvSource({"true, 409 EVENT_REPLAYED", "false, 200 DUPLICATE"})
    void theSameEventTwiceAtTheSameMomentPaysOnce(boolean copy, String expected) throws Exception {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        Request first = signed(body(event, order, "250"));
        Request second = copy ? first : signedLater(first.body());

        assertRace(
                () -> answer(first),
                () -> answer(second),
                WAITS_FOR_THE_ORDER,
                "200 ACCEPTED",
                expected);
        assertThat(payments(order)).hasSize(1);
        assertThat(orders.events(order)).hasSize(1);
    }

    @Test
    void twoEventsForOneOrderAtTheSameMomentPayOnce() throws Exception {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertRace(
                () -> answer(pay(event, order)),
                () -> answer(pay(newEvent(), order)),
                WAITS_FOR_THE_ORDER,
                "200 ACCEPTED",
                "200 ALREADY_PAID");
        assertThat(orders.events(order)).hasSize(1);
    }

    @Test
    void oneEventForTwoOrdersAtTheSameMomentPaysOne() throws Exception {
        UUID winner = orders.orderWith(OrderStatus.PLACED);
        UUID loser = orders.orderWith(OrderStatus.PLACED);
        assertRace(
                () -> answer(pay(event, winner)),
                () -> answer(pay(event, loser)),
                "INSERT INTO payment_events",
                "200 ACCEPTED",
                "409 EVENT_ID_REUSED");
        assertThat(orders.status(winner)).isEqualTo("ACCEPTED");
        assertUnpaid(loser);
    }

    @Test
    void cancellationBeforePaymentMeansARefund() throws Exception {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertRace(
                () -> cancel(order),
                () -> answer(pay(event, order)),
                WAITS_FOR_THE_ORDER,
                "200",
                "200 REFUND_DUE");
        assertThat(orders.status(order)).isEqualTo("CANCELLED");
        assertThat(refundDue(order)).isTrue();
    }

    @Test
    void paymentBeforeCancellationMeansNone() throws Exception {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertRace(
                () -> answer(pay(event, order)),
                () -> cancel(order),
                WAITS_FOR_THE_ORDER,
                "200 ACCEPTED",
                "200");
        assertThat(orders.status(order)).isEqualTo("CANCELLED");
        assertThat(refundDue(order)).isFalse();
    }

    /** The payment holds its order. The cleanup must neither wait for it nor cancel the order. */
    @Test
    void aPaymentInTheLastMomentIsNotOvertakenByTheCleanup() throws Exception {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        orders.makeOld(order, TOO_LONG);
        try (Blocker blocker = new Blocker(dataSource, "LOCK TABLE payment_events IN SHARE MODE")) {
            CompletableFuture<String> payment =
                    CompletableFuture.supplyAsync(() -> answer(pay(event, order)));
            BlockedStatement.await(jdbc, "INSERT INTO payment_events");
            orders.cancelUnpaid();
            assertThat(orders.status(order)).isEqualTo("PLACED");
            blocker.release();
            assertThat(payment.get(10, TimeUnit.SECONDS)).isEqualTo("200 ACCEPTED");
        }
        orders.cancelUnpaid();
        assertThat(orders.events(order)).containsExactly("PLACED>ACCEPTED by system");
    }

    /**
     * The trigger on orders reads the table of legal changes, so the cleanup stops in the middle.
     */
    @Test
    void aPaymentDuringTheCleanupMeansARefund() throws Exception {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        orders.makeOld(order, TOO_LONG);
        try (Blocker blocker =
                new Blocker(dataSource, "LOCK TABLE order_transitions IN ACCESS EXCLUSIVE MODE")) {
            CompletableFuture<Void> cleanup = CompletableFuture.runAsync(orders::cancelUnpaid);
            BlockedStatement.await(jdbc, "WITH due");
            CompletableFuture<String> payment =
                    CompletableFuture.supplyAsync(() -> answer(pay(event, order)));
            BlockedStatement.await(jdbc, WAITS_FOR_THE_ORDER);
            blocker.release();
            cleanup.get(10, TimeUnit.SECONDS);
            assertThat(payment.get(10, TimeUnit.SECONDS)).isEqualTo("200 REFUND_DUE");
        }
        assertThat(orders.events(order)).containsExactly("PLACED>CANCELLED by system");
        assertThat(refundDue(order)).isTrue();
    }

    @Test
    void aFailureHalfwayLeavesNothingAndTheSameRequestWorksLater() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        Request request = signed(body(event, order, "250"));
        try (BrokenTable _ = new BrokenTable(jdbc, "order_events")) {
            assertThat(answer(request)).isEqualTo("500 INTERNAL_ERROR");
        }
        assertUnpaid(order);
        assertThat(answer(request)).isEqualTo("200 ACCEPTED");
    }

    @Test
    void theDatabaseRefusesASecondPaymentEvenIfTheApplicationIsWrong() {
        UUID order = orders.orderWith(OrderStatus.CANCELLED);
        insertPayment(order, "ACCEPTED");
        insertPayment(order, "ALREADY_PAID");
        assertThatThrownBy(() -> insertPayment(order, "REFUND_DUE"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("one_payment_per_order");
    }

    @Test
    void anOrderIsNeverLockedOutsideATransaction() {
        UUID order = orders.orderWith(OrderStatus.PLACED);
        assertThatThrownBy(() -> orderPayments.lock(order))
                .isInstanceOf(IllegalStateException.class);
    }

    private static final Duration TOO_LONG = Duration.ofMinutes(61);
    private static final String WAITS_FOR_THE_ORDER = "SELECT id, status, total";

    /** Plays two requests against each other: the first has done its work but cannot commit yet. */
    private void assertRace(
            Supplier<String> first,
            Supplier<String> second,
            String secondWaitsAt,
            String firstAnswer,
            String secondAnswer)
            throws Exception {
        try (Connection other = dataSource.getConnection();
                Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("LOCK TABLE order_events IN SHARE MODE");
            CompletableFuture<String> winner = CompletableFuture.supplyAsync(first);
            BlockedStatement.await(jdbc, "INSERT INTO order_events");
            CompletableFuture<String> loser = CompletableFuture.supplyAsync(second);
            BlockedStatement.await(jdbc, secondWaitsAt);
            other.commit();
            other.setAutoCommit(true);
            assertThat(winner.get(10, TimeUnit.SECONDS)).isEqualTo(firstAnswer);
            assertThat(loser.get(10, TimeUnit.SECONDS)).isEqualTo(secondAnswer);
        }
    }

    private String cancel(UUID order) {
        return "" + statusOf(orders.changeStatus(orders.customer, order, "'status': 'CANCELLED'"));
    }

    private static String newEvent() {
        return "evt_" + UUID.randomUUID();
    }

    private static Request pay(String event, UUID order) {
        return signed(body(event, order, "250"));
    }

    private static String body(String event, UUID order, String amount) {
        return """
        {"id": "%s", "type": "payment.succeeded", "data": {"order_id": "%s", "amount": %s}}\
        """
                .formatted(event, order, amount);
    }

    private static Request signed(String body) {
        long now = Instant.now().getEpochSecond();
        return new Request(sign(now, body, ApiTest.WEBHOOK_SECRET), body);
    }

    /** As a provider does after a timeout. Another second gives another signature. */
    private static Request signedLater(String body) {
        long later = Instant.now().getEpochSecond() + 5;
        return new Request(sign(later, body, ApiTest.WEBHOOK_SECRET), body);
    }

    private static String sign(long time, String body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signature = mac.doFinal((time + "." + body).getBytes(StandardCharsets.UTF_8));
            return "t=" + time + ",v1=" + HexFormat.of().formatHex(signature);
        } catch (GeneralSecurityException exception) {
            throw new AssertionError(exception);
        }
    }

    private RestTestClient.ResponseSpec send(Request request, MediaType type, String token) {
        RestTestClient.RequestBodySpec post = client.post().uri("/api/payments/webhook");
        if (request.signature() != null) {
            post.header("X-Signature", request.signature());
        }
        if (token != null) {
            post.header("Authorization", "Bearer " + token);
        }
        if (type != null) {
            post.contentType(type);
        }
        if (request.body() != null) {
            // Bytes, so that the test client cannot rewrite them.
            post.body(request.body().getBytes(StandardCharsets.UTF_8));
        }
        return post.exchange();
    }

    private String answer(Request request) {
        return answer(send(request, MediaType.APPLICATION_JSON, null));
    }

    /** The status with the result or the error code, such as "200 ACCEPTED". */
    private static String answer(RestTestClient.ResponseSpec response) {
        var result = response.returnResult(String.class);
        String text = result.getResponseBody();
        var json = JsonMapper.shared().readTree(text);
        return result.getStatus().value()
                + " "
                + json.path("result").stringValue(json.path("code").stringValue(text));
    }

    private void assertUnpaid(UUID order) {
        assertThat(orders.status(order)).isEqualTo("PLACED");
        assertThat(orders.events(order)).isEmpty();
        assertThat(payments(order)).isEmpty();
    }

    private List<String> payments(UUID order) {
        return jdbc.sql(
                        """
                        SELECT concat_ws(' ', event_id, amount, result) FROM payment_events
                        WHERE order_id = :id ORDER BY received_at
                        """)
                .param("id", order)
                .query(String.class)
                .list();
    }

    private boolean refundDue(UUID order) {
        return jdbc.sql("SELECT refund_due FROM orders WHERE id = :id")
                .param("id", order)
                .query(Boolean.class)
                .single();
    }

    private int count(String sql, String value) {
        return jdbc.sql(sql).param("value", value).query(Integer.class).single();
    }

    private void insertPayment(UUID order, String result) {
        jdbc.sql(
                        """
                        INSERT INTO payment_events (event_id, order_id, amount, result, signature)
                        VALUES (:event, :order, 250, :result, encode(sha256('x'), 'hex'))
                        """)
                .param("event", newEvent())
                .param("order", order)
                .param("result", result)
                .update();
    }
}
