package com.indiaai.tomato.limits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.limits.RateLimitProperties.Limit;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

@Tag("fast")
class RateLimitPropertiesTests {

    private static final Limit ON = new Limit(1, Duration.ofSeconds(1), 1);
    private static final Limit OFF = new Limit(0, Duration.ofSeconds(1), 1);

    /** Opens the list of what was registered. */
    private static class Registered extends InterceptorRegistry {

        List<Object> all() {
            return getInterceptors();
        }
    }

    @Test
    void zeroRequestsSwitchALimitOff() {
        assertThat(registered(ON, ON)).hasSize(2);
        assertThat(registered(OFF, ON)).hasSize(1);
        assertThat(registered(OFF, OFF)).isEmpty();
    }

    @ParameterizedTest(name = "{3}")
    @CsvSource({
        "-1, 1, 1, question.requests must not be negative",
        "1, 0, 1, question.per must be positive",
        "1, 1, 0, question.burst must be positive"
    })
    void refusesValuesThatMakeNoSense(int requests, long seconds, int burst, String message) {
        Limit wrong = new Limit(requests, Duration.ofSeconds(seconds), burst);

        assertThatThrownBy(() -> new RateLimitProperties(ON, wrong))
                .hasMessage("tomato.limits." + message);
    }

    private static List<Object> registered(Limit user, Limit question) {
        Registered registry = new Registered();
        new RateLimitConfig(new RateLimitProperties(user, question)).addInterceptors(registry);
        return registry.all();
    }
}
