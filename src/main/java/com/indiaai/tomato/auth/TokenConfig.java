package com.indiaai.tomato.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
class TokenConfig {

    static final String ISSUER = "tomato";
    static final String AUDIENCE = "tomato-api";
    static final String ROLE_CLAIM = "role";
    static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    JwtEncoder jwtEncoder(AuthProperties properties) {
        return NimbusJwtEncoder.withSecretKey(key(properties)).algorithm(ALGORITHM).build();
    }

    @Bean
    JwtDecoder jwtDecoder(AuthProperties properties, Clock clock) {
        // The algorithm is fixed here. The one named in the token is never trusted.
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withSecretKey(key(properties)).macAlgorithm(ALGORITHM).build();
        decoder.setJwtValidator(claims(clock));
        return decoder;
    }

    /**
     * Spring's default checks neither the audience nor our role, and accepts a token without an
     * expiry.
     */
    private static OAuth2TokenValidator<Jwt> claims(Clock clock) {
        JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ZERO);
        expiry.setAllowEmptyExpiryClaim(false);
        expiry.setClock(clock);
        return new DelegatingOAuth2TokenValidator<>(
                List.of(
                        expiry,
                        new JwtClaimValidator<Object>(JwtClaimNames.ISS, ISSUER::equals),
                        new JwtClaimValidator<List<String>>(
                                JwtClaimNames.AUD, aud -> aud != null && aud.contains(AUDIENCE)),
                        new JwtClaimValidator<Object>(JwtClaimNames.SUB, TokenConfig::isAccountId),
                        new JwtClaimValidator<Object>(ROLE_CLAIM, TokenConfig::isRole)));
    }

    private static boolean isAccountId(Object subject) {
        try {
            return subject instanceof String text && UUID.fromString(text).toString().equals(text);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static boolean isRole(Object claim) {
        for (Role role : Role.values()) {
            if (role.name().equals(claim)) {
                return true;
            }
        }
        return false;
    }

    private static SecretKey key(AuthProperties properties) {
        return new SecretKeySpec(
                properties.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
