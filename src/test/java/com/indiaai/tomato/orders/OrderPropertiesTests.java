package com.indiaai.tomato.orders;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("fast")
class OrderPropertiesTests {

    private static final Duration MINUTE = Duration.ofMinutes(1);

    @Test
    void refusesValuesThatMakeNoSense() {
        expectRefusal(BigDecimal.ZERO, MINUTE, MINUTE, "default-total");
        expectRefusal(BigDecimal.TEN, Duration.ofSeconds(-1), MINUTE, "unpaid-for");
        expectRefusal(BigDecimal.TEN, null, MINUTE, "unpaid-for");
        expectRefusal(BigDecimal.TEN, MINUTE, Duration.ZERO, "unpaid-check-every");
        assertThatCode(() -> new OrderProperties(BigDecimal.TEN, Duration.ZERO, MINUTE))
                .as("0 switches it off")
                .doesNotThrowAnyException();
    }

    private static void expectRefusal(
            BigDecimal defaultTotal, Duration unpaidFor, Duration checkEvery, String setting) {
        assertThatThrownBy(() -> new OrderProperties(defaultTotal, unpaidFor, checkEvery))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tomato.orders." + setting);
    }
}
