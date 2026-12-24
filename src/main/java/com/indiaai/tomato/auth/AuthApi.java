package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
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
    @Refusals(ErrorCode.INVALID_CREDENTIALS)
    AuthController.LoginResponse login(AuthController.LoginRequest request);

    @Operation(summary = "Show who the token belongs to")
    AuthController.User me(Caller caller);
}
