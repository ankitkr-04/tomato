package com.indiaai.tomato.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.ApiTest;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.client.RestTestClient;

@ApiTest
class TokenTests {

    private static final String OTHER_SECRET = "another-secret-with-more-than-32-bytes";

    @Autowired private RestTestClient client;

    @Test
    void acceptsATokenWithAllRequiredClaims() throws Exception {
        assertThat(statusFor(signed(claims -> {}))).isEqualTo(200);
    }

    @Test
    void refusesEveryBrokenToken() throws Exception {
        Instant now = Instant.now();
        Map<String, String> broken = new LinkedHashMap<>();
        broken.put(
                "signed with another key",
                sign(validClaims().build(), JWSAlgorithm.HS256, OTHER_SECRET));
        broken.put(
                "other algorithm, right key",
                sign(validClaims().build(), JWSAlgorithm.HS384, longSecret()));
        broken.put("no signature", new PlainJWT(validClaims().build()).serialize());
        broken.put("role changed after signing", withChangedRole(signed(claims -> {})));
        broken.put(
                "expired", signed(claims -> claims.expirationTime(Date.from(now.minusSeconds(2)))));
        broken.put("no expiry", signed(claims -> claims.expirationTime(null)));
        broken.put("wrong issuer", signed(claims -> claims.issuer("someone-else")));
        broken.put("wrong audience", signed(claims -> claims.audience("another-api")));
        broken.put("no audience", signed(claims -> claims.audience((String) null)));
        broken.put("unknown role", signed(claims -> claims.claim("role", "SUPERUSER")));
        broken.put("no role", signed(claims -> claims.claim("role", null)));
        broken.put("subject is not an ID", signed(claims -> claims.subject("42")));
        broken.put("not a token", "abc.def.ghi");

        broken.forEach((reason, token) -> assertThat(statusFor(token)).as(reason).isEqualTo(401));
    }

    @Test
    void refusalNamesTheSchemeAndUsesTheErrorFormat() {
        client.get()
                .uri("/api/me")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .valueEquals("WWW-Authenticate", "Bearer")
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("UNAUTHENTICATED");
    }

    private int statusFor(String token) {
        return client.get()
                .uri("/api/me")
                .header("Authorization", "Bearer " + token)
                .exchange()
                .returnResult()
                .getStatus()
                .value();
    }

    private static String signed(Consumer<JWTClaimsSet.Builder> change) throws Exception {
        JWTClaimsSet.Builder claims = validClaims();
        change.accept(claims);
        return sign(claims.build(), JWSAlgorithm.HS256, ApiTest.SECRET);
    }

    private static JWTClaimsSet.Builder validClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer("tomato")
                .audience("tomato-api")
                .subject(UUID.randomUUID().toString())
                .claim("role", "CUSTOMER")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(60)));
    }

    private static String sign(JWTClaimsSet claims, JWSAlgorithm algorithm, String secret)
            throws Exception {
        SignedJWT token = new SignedJWT(new JWSHeader(algorithm), claims);
        token.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        return token.serialize();
    }

    /** HS384 needs 48 bytes. Zero bytes at the end give the same HMAC key as the real secret. */
    private static String longSecret() {
        return ApiTest.SECRET + "\0".repeat(48 - ApiTest.SECRET.length());
    }

    private static String withChangedRole(String token) {
        String[] parts = token.split("\\.", 3);
        String payload =
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String changed = payload.replace("CUSTOMER", "ADMIN");
        assertThat(changed).isNotEqualTo(payload);
        String encoded =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(changed.getBytes(StandardCharsets.UTF_8));
        return parts[0] + "." + encoded + "." + parts[2];
    }
}
