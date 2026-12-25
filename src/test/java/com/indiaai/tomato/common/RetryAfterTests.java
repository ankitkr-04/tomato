package com.indiaai.tomato.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;

@Tag("fast")
class RetryAfterTests {

    /** Rounded down, a wait of 3 ms would become "come back in 0 seconds". */
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"PT0.003S, 1", "PT1S, 1", "PT1.001S, 2", "PT1H, 3600"})
    void namesWholeSecondsRoundedUp(Duration wait, String header) {
        ApiException refusal = ApiException.tooManyRequests(wait);

        HttpHeaders headers = new ApiExceptionHandler().handleExpected(refusal).getHeaders();

        assertThat(headers.getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo(header);
    }
}
