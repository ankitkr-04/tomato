package com.indiaai.tomato.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("fast")
class CancellationRulesTests {

    @ParameterizedTest
    @CsvSource({
        "ACCEPTED,  CUSTOMER,   CHANGED_MIND,         false",
        "ACCEPTED,  CUSTOMER,   ITEM_UNAVAILABLE,     false",
        "ACCEPTED,  CUSTOMER,   NOT_GIVEN,            false",
        "ACCEPTED,  RESTAURANT, ITEM_UNAVAILABLE,     true",
        "ACCEPTED,  RESTAURANT, CHANGED_MIND,         true",
        "ACCEPTED,  RESTAURANT, NOT_GIVEN,            true",
        "ACCEPTED,  ADMIN,      OTHER,                true",
        "READY,     ADMIN,      NO_RIDER_FOUND,       true",
        "READY,     ADMIN,      CHANGED_MIND,         false",
        "READY,     ADMIN,      NOT_GIVEN,            true",
        "PICKED_UP, RIDER,      CUSTOMER_UNREACHABLE, false",
        "PICKED_UP, RIDER,      RIDER_PROBLEM,        true",
        "PICKED_UP, RIDER,      NOT_GIVEN,            true",
        "PICKED_UP, ADMIN,      CUSTOMER_UNREACHABLE, false",
        "PICKED_UP, ADMIN,      OTHER,                true"
    })
    void onlyTheCustomersOwnDoingCostsTheRefund(
            OrderStatus before, Role endedBy, EndReason reason, boolean refundDue) {
        assertThat(CancellationRules.refundDue(before, endedBy, reason)).isEqualTo(refundDue);
    }

    @ParameterizedTest
    @EnumSource(EndReason.class)
    void anUnpaidOrderNeverHasARefund(EndReason reason) {
        for (Role role : Role.values()) {
            assertThat(CancellationRules.refundDue(OrderStatus.PLACED, role, reason)).isFalse();
        }
    }

    @Test
    void anyReasonTextIsAccepted() {
        assertThat(EndReason.from(null)).isEqualTo(EndReason.NOT_GIVEN);
        assertThat(EndReason.from("  ")).isEqualTo(EndReason.NOT_GIVEN);
        assertThat(EndReason.from(" changed_mind ")).isEqualTo(EndReason.CHANGED_MIND);
        assertThat(EndReason.from("the soup was cold")).isEqualTo(EndReason.OTHER);
        assertThat(EndReason.from("not_paid")).as("only the system").isEqualTo(EndReason.OTHER);
    }
}
