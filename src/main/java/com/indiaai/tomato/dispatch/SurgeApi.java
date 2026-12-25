package com.indiaai.tomato.dispatch;

import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Documentation text for {@link SurgeController}. */
@Tag(name = "Dispatch")
interface SurgeApi {

    @Operation(
            summary = "Where orders wait for want of riders (admin only)",
            description =
                    """
                    `waiting_orders` are ready and nobody has been asked, `free_riders` are online and have nothing to do. \
                    `restaurants` holds those with waiting orders, most waiting first, at most 50. With `surge` true, more \
                    orders wait around this restaurant than riders are free there. Dispatch then first asks a rider who is \
                    already collecting at the same restaurant, if the second customer gets the food at most 6 minutes later.\
                    """)
    @Refusals({ErrorCode.FORBIDDEN, ErrorCode.BUSY})
    SurgeController.SurgeState show();
}
