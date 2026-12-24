package com.indiaai.tomato.auth;

import java.util.UUID;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;

/** Makes {@link Caller} the principal, so controllers never read token claims themselves. */
class CallerAuthentication extends AbstractAuthenticationToken {

    private final transient Caller caller;

    private CallerAuthentication(Caller caller) {
        super(AuthorityUtils.createAuthorityList("ROLE_" + caller.role()));
        this.caller = caller;
        setAuthenticated(true);
    }

    /** Subject and role were already checked by the decoder, see {@link TokenConfig}. */
    static CallerAuthentication from(Jwt token) {
        return new CallerAuthentication(
                new Caller(
                        UUID.fromString(token.getSubject()),
                        Role.valueOf(token.getClaimAsString(TokenConfig.ROLE_CLAIM)),
                        token.getExpiresAt()));
    }

    @Override
    public Caller getPrincipal() {
        return caller;
    }

    @Override
    public Object getCredentials() {
        return null;
    }
}
