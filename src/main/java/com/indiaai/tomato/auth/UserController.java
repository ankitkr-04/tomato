package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.GeoPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserController implements UserApi {

    static final String PATH = "/api/users";

    record CreateUserRequest(
            @NotNull @Pattern(regexp = AccountService.USERNAME_RULE) String username,
            @NotNull
                    @Utf8Size(
                            min = AccountService.MIN_PASSWORD_BYTES,
                            max = AccountService.MAX_PASSWORD_BYTES)
                    String password,
            @NotNull Role role,
            @Min(RiderCapacity.MIN) @Max(RiderCapacity.MAX) Integer capacity,
            @Valid GeoPoint location) {}

    private final AccountService accounts;

    UserController(AccountService accounts) {
        this.accounts = accounts;
    }

    @Override
    @PostMapping(PATH)
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.Account create(@Valid @RequestBody CreateUserRequest request) {
        return accounts.create(
                request.username(),
                request.password(),
                request.role(),
                request.capacity(),
                request.location());
    }
}
