package com.indiaai.tomato.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("fast")
class StartupRulesTests {

    private static final String SECRET = "x".repeat(32);
    private static final String PASSWORD = "twelve bytes";

    @ParameterizedTest
    @NullSource
    @ValueSource(
            strings = {
                "",
                "                                        ",
                "31-bytes-are-not-enough-for-key"
            })
    void refusesAMissingOrShortSecret(String secret) {
        assertThatThrownBy(() -> settings(secret, "", ""))
                .hasMessageContaining("TOMATO_JWT_SECRET")
                .hasMessageNotContaining("31-bytes");
    }

    @Test
    void refusesHalfOfTheAdminSettings() {
        assertThatThrownBy(() -> settings(SECRET, "admin", "")).hasMessageContaining("both");
        assertThatThrownBy(() -> settings(SECRET, "", PASSWORD)).hasMessageContaining("both");
    }

    @Test
    void refusesAnAdminThatBreaksTheAccountRules() {
        assertThatThrownBy(() -> settings(SECRET, "admin", "too short"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings(SECRET, "a", PASSWORD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsNoAdminOrACompleteOne() {
        assertThatCode(() -> settings(SECRET, "", "")).doesNotThrowAnyException();
        assertThatCode(() -> settings(SECRET, "admin", PASSWORD)).doesNotThrowAnyException();
    }

    @Test
    void neverPrintsSecrets() {
        assertThat(settings(SECRET, "admin", PASSWORD).toString()).doesNotContain(SECRET, PASSWORD);
    }

    private static AuthProperties settings(String secret, String admin, String password) {
        return new AuthProperties(secret, Duration.ofHours(24), admin, password);
    }
}
