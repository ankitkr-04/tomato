package com.indiaai.tomato.evaluation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Documentation text for {@link ActorController}. */
@Tag(name = "Evaluation", description = "For automated tests; exists only when enabled")
interface ActorApi {

    @Operation(
            summary = "Create test riders, restaurants and customers with tokens",
            description =
                    """
                    Every call creates new actors. Missing counts mean 0, a missing `rider_capacity` means 2. Restaurants \
                    are placed exactly at `near`, riders and customers within 2 km of it. For riders this counts as the \
                    first ping, so they are online for 60 seconds.\
                    """)
    ActorController.ActorsResponse create(ActorController.ActorsRequest request);
}
