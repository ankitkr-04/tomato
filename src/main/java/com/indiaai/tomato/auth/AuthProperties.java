package com.indiaai.tomato.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** Checked while the application starts, so a missing secret stops it instead of weakening it. */
@ConfigurationProperties("tomato.auth")
record AuthProperties(
        String jwtSecret, Duration tokenLifetime, String adminUsername, String adminPassword) {

    private static final int MIN_SECRET_BYTES = 32;

    AuthProperties {
        if (!StringUtils.hasText(jwtSecret)
                || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "TOMATO_JWT_SECRET must have at least " + MIN_SECRET_BYTES + " bytes");
        }
        if (tokenLifetime == null || !tokenLifetime.isPositive()) {
            throw new IllegalArgumentException("tomato.auth.token-lifetime must be positive");
        }
        if (StringUtils.hasText(adminUsername) != StringUtils.hasText(adminPassword)) {
            throw new IllegalArgumentException(
                    "Set both TOMATO_ADMIN_USERNAME and TOMATO_ADMIN_PASSWORD, or neither");
        }
        if (StringUtils.hasText(adminUsername) && !validAdmin(adminUsername, adminPassword)) {
            throw new IllegalArgumentException(
                    "The admin username or password breaks the rules for accounts");
        }
    }

    private static boolean validAdmin(String username, String password) {
        int bytes = password.getBytes(StandardCharsets.UTF_8).length;
        return username.matches(AccountService.USERNAME_RULE)
                && bytes >= AccountService.MIN_PASSWORD_BYTES
                && bytes <= AccountService.MAX_PASSWORD_BYTES;
    }

    boolean hasAdmin() {
        return StringUtils.hasText(adminUsername);
    }

    /** The generated text would contain both secrets. */
    @Override
    public String toString() {
        return "AuthProperties[tokenLifetime=" + tokenLifetime + "]";
    }
}
