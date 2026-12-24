package com.indiaai.tomato.payments;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.indiaai.tomato.common.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("fast")
class WebhookSignatureTests {

    private static final String SECRET = "whsec_aiopen_r2_test";
    private static final long SIGNED_AT = 1766577600;
    private static final String BODY =
            """
            {"id":"evt_1","type":"payment.succeeded","data":{"order_id":"x","amount":250}}\
            """;

    /** Calculated with openssl, so that it cannot repeat a mistake of the application. */
    private static final String V1 =
            "1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c";

    private static final String WRONG = "0".repeat(64);
    private static final String GOOD = "t=" + SIGNED_AT + ",v1=" + V1;

    @Test
    void acceptsASignatureMadeElsewhere() {
        assertThat(verify(GOOD, BODY)).isEqualTo(V1);
    }

    @Test
    void acceptsEveryHarmlessWayToWriteTheHeader() {
        assertAccepted("v1=" + V1 + ", t=" + SIGNED_AT);
        assertAccepted("t=" + SIGNED_AT + ",v1=" + V1.toUpperCase(Locale.ROOT));
        assertAccepted("t=" + SIGNED_AT + ",v1=" + WRONG + ",v1=" + V1);
        assertAccepted("t=" + SIGNED_AT + ",v0=abc,v1=" + V1 + ",secret=a=b,,x");
        assertAccepted("t=" + SIGNED_AT + (",v1=" + WRONG).repeat(4) + ",v1=" + V1);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
            strings = {
                "",
                ",",
                "t",
                "t=1766577600",
                "v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=-1766577600,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=+1766577600,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=1766577600.0,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=99999999999999999999999999,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=1766577600,t=1766577600,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=1766577600,v1=",
                "t=1766577600,v1=abc",
                "t=1766577600,v1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c00",
                "t=1766577600,v1=zz55555555555555555555555555555555555555555555555555555555555555",
                "t=1766577600,V1=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c",
                "t=1766577600,v2=1293e170f995b6f4be4b3c2ec83f9824efe72c2feb5c02afedb5c741812f0d7c"
            })
    void refusesEveryOtherHeader(String header) {
        assertRefused(header, BODY);
    }

    @Test
    void limitsTheNumberOfSignatures() {
        assertRefused("t=" + SIGNED_AT + (",v1=" + WRONG).repeat(5) + ",v1=" + V1, BODY);
    }

    @Test
    void refusesWhatWasChangedAfterSigning() {
        assertRefused(GOOD, BODY.replace("250", "1"));
        assertRefused(GOOD, BODY + " ");
        assertRefused(GOOD, "");
        assertRefused("t=" + (SIGNED_AT + 1) + ",v1=" + V1, BODY);
        assertThatThrownBy(() -> at(SIGNED_AT, "another secret").verify(GOOD, BODY.getBytes(UTF_8)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void allowsFiveMinutesInBothDirections() {
        for (long now : new long[] {SIGNED_AT - 300, SIGNED_AT + 300}) {
            assertThatCode(() -> at(now, SECRET).verify(GOOD, BODY.getBytes(UTF_8)))
                    .doesNotThrowAnyException();
        }
        for (long now : new long[] {SIGNED_AT - 301, SIGNED_AT + 301}) {
            assertThatThrownBy(() -> at(now, SECRET).verify(GOOD, BODY.getBytes(UTF_8)))
                    .isInstanceOf(ApiException.class);
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void theApplicationDoesNotStartWithoutASecret(String secret) {
        assertThatThrownBy(() -> new PaymentProperties(secret))
                .hasMessageContaining("TOMATO_PAYMENT_WEBHOOK_SECRET");
    }

    @Test
    void neverPrintsTheSecret() {
        assertThat(new PaymentProperties(SECRET).toString()).doesNotContain(SECRET);
    }

    private static void assertAccepted(String header) {
        assertThatCode(() -> verify(header, BODY)).as(header).doesNotThrowAnyException();
    }

    private static void assertRefused(String header, String body) {
        assertThatThrownBy(() -> verify(header, body))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        refusal ->
                                assertThat(refusal.problem().code())
                                        .isEqualTo("INVALID_SIGNATURE"));
    }

    private static String verify(String header, String body) {
        return at(SIGNED_AT, SECRET).verify(header, body.getBytes(UTF_8));
    }

    private static WebhookSignature at(long now, String secret) {
        return new WebhookSignature(
                new PaymentProperties(secret),
                Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC));
    }
}
