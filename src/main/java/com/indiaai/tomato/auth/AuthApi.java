package com.indiaai.tomato.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Documentation text for {@link AuthController}. */
@Tag(name = "Login")
interface AuthApi {

    @Operation(
            summary = "Log in",
            description =
                    "Returns a token that is valid for 24 hours. "
                            + "Send it as `Authorization: Bearer <token>`.")
    AuthController.LoginResponse login(AuthController.LoginRequest request);

    @Operation(summary = "Show who the token belongs to")
    AuthController.User me(Caller caller);
}
