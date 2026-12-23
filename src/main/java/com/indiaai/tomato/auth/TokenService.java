package com.indiaai.tomato.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Issues the only kind of token this system knows. See SPEC-0001. */
@Service
public class TokenService {

    public record IssuedToken(String value, Instant expiresAt) {}

    private final JwtEncoder encoder;
    private final AuthProperties properties;
    private final Clock clock;

    TokenService(JwtEncoder encoder, AuthProperties properties, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    public IssuedToken issue(UUID accountId, Role role) {
        // A JWT stores whole seconds, so the reported expiry must not promise more.
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(properties.tokenLifetime());
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .issuer(TokenConfig.ISSUER)
                        .audience(List.of(TokenConfig.AUDIENCE))
                        .subject(accountId.toString())
                        .claim(TokenConfig.ROLE_CLAIM, role.name())
                        .issuedAt(issuedAt)
                        .expiresAt(expiresAt)
                        .build();
        JwsHeader header = JwsHeader.with(TokenConfig.ALGORITHM).type("JWT").build();
        return new IssuedToken(
                encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(),
                expiresAt);
    }
}
