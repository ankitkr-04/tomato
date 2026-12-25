package com.indiaai.tomato.dispatch;

import static com.indiaai.tomato.orders.TestOrders.statusOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;

/** One step at a time. {@link DispatchRaceTests} has what happens at the same moment. */
@ApiTest
@Import(TestDispatch.class)
class OfferTests {

    private static final int OFFER_SECONDS = 30;

    @Autowired private TestDispatch dispatch;
    @Autowired private TestUsers users;
    @Autowired private JdbcClient jdbc;

    @BeforeEach
    void startFresh() {
        dispatch.startFresh();
    }

    @Test
    void theNearestFreeRiderGetsTheOffer() {
        User offline = dispatch.riderAt(100);
        jdbc.sql(
                        "UPDATE rider_locations SET received_at = now() - interval '61 s' WHERE rider_id = :id")
                .param("id", offline.id())
                .update();
        User full = dispatch.riderAt(200);
        jdbc.sql("UPDATE riders SET load = 2 WHERE id = :id").param("id", full.id()).update();
        User farther = dispatch.riderAt(900);
        User nearest = dispatch.riderAt(300);

        UUID order = dispatch.readyOrder();
        dispatch.runDueSteps();

        assertThat(dispatch.offeredTo(nearest)).containsExactly(order);
        for (User other : List.of(offline, full, farther)) {
            assertThat(dispatch.offeredTo(other)).isEmpty();
        }
        assertThat(dispatch.load(nearest)).isEqualTo(1);
    }

    @Test
    void onlyReadyOrdersAreOffered() {
        User rider = dispatch.riderAt(100);
        dispatch.orders.orderWith(OrderStatus.ACCEPTED);
        dispatch.runDueSteps();

        assertThat(dispatch.offeredTo(rider)).isEmpty();
    }

    @Test
    void theRadiusGrowsAfterThirtySecondsAndNeverBeyondTenKilometres() {
        User tooFar = dispatch.riderAt(10_100);
        User far = dispatch.riderAt(7000);
        UUID order = dispatch.readyOrder();
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(far)).isEmpty();

        dispatch.letPass(order, 28);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(far)).isEmpty();

        dispatch.letPass(order, 3);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(far)).containsExactly(order);
        assertThat(dispatch.offeredTo(tooFar)).isEmpty();
    }

    @Test
    void theListHasExactlyTheFieldsOfTheBrief() {
        User rider = dispatch.riderAt(100);
        UUID first = dispatch.readyOrder();
        dispatch.runDueSteps();
        UUID second = dispatch.readyOrder();
        dispatch.runDueSteps();

        String expected =
                """
                {"offers": [{"offer_id": "%s", "order_id": "%s"}, {"offer_id": "%s", "order_id": "%s"}]}
                """
                        .formatted(
                                dispatch.lastOffer(first),
                                first,
                                dispatch.lastOffer(second),
                                second);
        for (User caller : List.of(rider, dispatch.orders.admin)) {
            dispatch.list(caller, rider.id())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .json(expected, JsonCompareMode.STRICT);
        }
        dispatch.list(dispatch.riderAt(5000), rider.id()).expectStatus().isForbidden();
    }

    @Test
    void acceptingGivesTheOrderItsRiderAndMayBeRepeated() {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        UUID offer = dispatch.lastOffer(order);

        for (int request = 1; request <= 2; request++) {
            dispatch.accept(rider, rider.id(), offer)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .json(
                            """
                            {"result": "ACCEPTED", "offer_id": "%s", "order_id": "%s"}
                            """
                                    .formatted(offer, order),
                            JsonCompareMode.STRICT);
        }

        dispatch.orders
                .get(rider, order)
                .expectBody()
                .jsonPath("$.rider_id")
                .isEqualTo(rider.id().toString())
                .jsonPath("$.status")
                .isEqualTo("READY");
        assertThat(dispatch.offeredTo(rider)).isEmpty();
        assertThat(dispatch.load(rider)).isEqualTo(1);

        dispatch.letPass(order, OFFER_SECONDS + 1);
        dispatch.runDueSteps();
        assertThat(dispatch.offerStatuses(order)).containsExactly("ACCEPTED");
        assertThat(dispatch.hasJob(order)).isFalse();
        assertThat(statusOf(dispatch.accept(rider, rider.id(), offer))).isEqualTo(200);
    }

    @Test
    void nobodyElseCanAccept() {
        User rider = dispatch.riderAt(100);
        User other = users.createComplete(Role.RIDER);
        UUID order = offeredOrder();
        UUID offer = dispatch.lastOffer(order);

        assertThat(statusOf(dispatch.accept(other, other.id(), offer))).isEqualTo(404);
        assertThat(statusOf(dispatch.accept(other, rider.id(), offer))).isEqualTo(403);
        assertThat(statusOf(dispatch.accept(dispatch.orders.admin, rider.id(), offer)))
                .isEqualTo(403);
        assertThat(statusOf(dispatch.accept(rider, rider.id(), UUID.randomUUID()))).isEqualTo(404);
        assertThat(dispatch.offerStatuses(order)).containsExactly("PENDING");
    }

    /** The rider is late, whether or not a worker has noticed. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anAcceptAfterThirtySecondsIsRefused(boolean workerHasSeenIt) {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        UUID offer = dispatch.lastOffer(order);
        dispatch.letPass(order, OFFER_SECONDS);
        if (workerHasSeenIt) {
            dispatch.runDueSteps();
        }

        assertThat(dispatch.offeredTo(rider)).isEmpty();
        expectCode(dispatch.accept(rider, rider.id(), offer), 409, "OFFER_EXPIRED");
    }

    @Test
    void anOfferIsOpenUntilItsLastSecond() {
        User rider = dispatch.riderAt(100);
        UUID order = offeredOrder();
        dispatch.letPass(order, OFFER_SECONDS - 2);
        dispatch.runDueSteps();

        assertThat(dispatch.offeredTo(rider)).containsExactly(order);
        assertThat(statusOf(dispatch.accept(rider, rider.id(), dispatch.lastOffer(order))))
                .isEqualTo(200);
    }

    @Test
    void anUnansweredOfferMovesOnAndComesBackOnlyWhenNobodyElseIsLeft() {
        User nearest = dispatch.riderAt(100);
        User second = dispatch.riderAt(800);
        UUID order = offeredOrder();
        assertThat(dispatch.offeredTo(nearest)).containsExactly(order);

        dispatch.letPass(order, OFFER_SECONDS);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(second)).containsExactly(order);
        assertThat(dispatch.load(nearest)).isZero();

        // The second offer ends as well. The first rider was asked 30 seconds ago, the second just
        // now.
        dispatch.letPass(order, OFFER_SECONDS);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(nearest)).containsExactly(order);
        assertThat(dispatch.offerStatuses(order)).containsExactly("EXPIRED", "EXPIRED", "PENDING");
        assertThat(dispatch.load(second)).isZero();
    }

    @Test
    void theSameRiderIsAskedAgainAfterThirtySecondsAndNotBefore() {
        User only = dispatch.riderAt(100);
        UUID order = offeredOrder();
        dispatch.letPass(order, OFFER_SECONDS);
        dispatch.runDueSteps();

        dispatch.letPass(order, 28);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(only)).isEmpty();
        assertThat(dispatch.load(only)).isZero();

        dispatch.letPass(order, 3);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(only)).containsExactly(order);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELIVERED", "DELIVERY_FAILED"})
    void theEndOfADeliveryFreesOnePlace(String end) {
        User rider = dispatch.riderAt(100);
        UUID delivered = acceptedOrder(rider);
        acceptedOrder(rider);
        assertThat(dispatch.load(rider)).isEqualTo(2);

        dispatch.change(rider, delivered, "PICKED_UP", 200);
        assertThat(dispatch.load(rider)).isEqualTo(2);
        dispatch.change(rider, delivered, end, 200);
        dispatch.change(rider, delivered, end, 200);

        assertThat(dispatch.load(rider)).isEqualTo(1);
        assertThat(dispatch.offerStatuses(delivered)).containsExactly("ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancellingEndsTheOfferAndFreesThePlace(boolean accepted) {
        User rider = dispatch.riderAt(100);
        UUID order = accepted ? acceptedOrder(rider) : offeredOrder();
        UUID offer = dispatch.lastOffer(order);

        dispatch.change(dispatch.orders.admin, order, "CANCELLED", 200);

        assertThat(dispatch.load(rider)).isZero();
        assertThat(dispatch.offeredTo(rider)).isEmpty();
        expectCode(dispatch.accept(rider, rider.id(), offer), 409, "OFFER_UNAVAILABLE");

        dispatch.letPass(order, OFFER_SECONDS + 1);
        dispatch.runDueSteps();
        assertThat(dispatch.offerStatuses(order)).containsExactly("CANCELLED");
        assertThat(dispatch.hasJob(order)).isFalse();
    }

    @Test
    void anOrderWaitsUntilARiderComesOnline() {
        UUID order = dispatch.readyOrder();
        dispatch.runDueSteps();
        assertThat(dispatch.hasJob(order)).isTrue();

        User rider = dispatch.riderAt(100);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(rider)).as("before the next search is due").isEmpty();

        dispatch.letPass(order, 1);
        dispatch.runDueSteps();
        assertThat(dispatch.offeredTo(rider)).containsExactly(order);
    }

    @Test
    void aRiderSeesAnOrderOnlyWhileItIsOfferedOrTheirs() {
        User rider = dispatch.riderAt(100);
        UUID order = dispatch.readyOrder();
        assertThat(statusOf(dispatch.orders.get(rider, order))).isEqualTo(404);

        dispatch.runDueSteps();
        assertThat(statusOf(dispatch.orders.get(rider, order))).isEqualTo(200);
        assertThat(statusOf(dispatch.orders.get(users.createComplete(Role.RIDER), order)))
                .isEqualTo(404);
        expectCode(
                dispatch.orders.changeStatus(rider, order, "'status': 'PICKED_UP'"),
                409,
                "ILLEGAL_TRANSITION");
        expectCode(
                dispatch.orders.changeStatus(rider, order, "'status': 'CANCELLED'"),
                403,
                "FORBIDDEN");

        dispatch.letPass(order, OFFER_SECONDS);
        assertThat(statusOf(dispatch.orders.get(rider, order))).isEqualTo(404);
    }

    private UUID offeredOrder() {
        UUID order = dispatch.readyOrder();
        dispatch.runDueSteps();
        return order;
    }

    private UUID acceptedOrder(User rider) {
        UUID order = offeredOrder();
        assertThat(statusOf(dispatch.accept(rider, rider.id(), dispatch.lastOffer(order))))
                .isEqualTo(200);
        return order;
    }

    private static void expectCode(RestTestClient.ResponseSpec response, int status, String code) {
        response.expectStatus().isEqualTo(status).expectBody().jsonPath("$.code").isEqualTo(code);
    }
}
