package com.indiaai.tomato.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController implements AuthApi {

    static final String LOGIN_PATH = "/api/auth/login";

    record LoginRequest(
            @NotNull @Pattern(regexp = AccountService.USERNAME_RULE) String username,
            @NotNull @Utf8Size(max = AccountService.MAX_PASSWORD_BYTES) String password) {}

    record User(UUID id, Role role) {}

    record LoginResponse(String token, Instant expiresAt, User user) {}

    private final AccountService accounts;

    AuthController(AccountService accounts) {
        this.accounts = accounts;
    }

    @Override
    @PostMapping(LOGIN_PATH)
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        AccountService.Session session = accounts.login(request.username(), request.password());
        return new LoginResponse(
                session.token().value(),
                session.token().expiresAt(),
                new User(session.id(), session.role()));
    }

    @Override
    @GetMapping("/api/me")
    public User me(@AuthenticationPrincipal Caller caller) {
        return new User(caller.id(), caller.role());
    }
}
