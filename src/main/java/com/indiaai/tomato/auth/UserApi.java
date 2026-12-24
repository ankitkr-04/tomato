package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Documentation text for {@link UserController}. */
@Tag(name = "Users")
interface UserApi {

    @Operation(
            summary = "Create a customer, restaurant or rider (admin only)",
            description =
                    """
                    `capacity` is only for riders and defaults to 2. `location` is required for a restaurant, optional for a \
                    customer and refused for a rider.\
                    """)
    @Refusals({ErrorCode.FORBIDDEN, ErrorCode.USERNAME_TAKEN})
    AccountService.Account create(UserController.CreateUserRequest request);
}
