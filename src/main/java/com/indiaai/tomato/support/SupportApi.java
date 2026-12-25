package com.indiaai.tomato.support;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.Refusals;
import com.indiaai.tomato.support.DelayService.Delays;
import com.indiaai.tomato.support.SupportService.SupportAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Documentation text for {@link SupportController}. */
@Tag(name = "Support")
interface SupportApi {

    @Operation(
            summary = "Ask about an order",
            description =
                    """
                    Such as "where is my order?" or "why is it late?", 1 to 500 characters in any language. The answer \
                    is in English. Without `order_id`, a complete order ID inside the question counts, and for customers \
                    otherwise their newest unfinished order. Everybody who may read the order may ask about it.

                    `facts` holds all that the answer was built from. `answered_by` is `MODEL` when an AI model worded the \
                    facts and its text passed our check, else `TEMPLATE`. `tool_calls` says who asked for each fact.

                    If the server runs without the fixed text and no model answers, the result is 503 `AI_UNAVAILABLE`.\
                    """)
    @Refusals(ErrorCode.NOT_FOUND)
    SupportAnswer ask(Caller caller, SupportController.AskRequest request);

    @Operation(
            summary = "Orders that are held up, with reasons (admin only)",
            description =
                    """
                    Unfinished orders that are late or wait for their payment, the latest first. The reason is the step \
                    furthest above its planned time. Looks at the oldest 1,000 unfinished orders; `truncated` is true \
                    when there are more.\
                    """)
    @Refusals({ErrorCode.FORBIDDEN, ErrorCode.BUSY})
    Delays delays();
}
