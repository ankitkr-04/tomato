package com.indiaai.tomato.support;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.orders.OrderQuestions;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.support.AnswerWriter.Draft;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/** Answers a question about an order. See ADR-0009. */
@Service
@EnableConfigurationProperties(SupportProperties.class)
class SupportService {

    private static final Logger log = LoggerFactory.getLogger(SupportService.class);

    enum Author {
        MODEL,
        TEMPLATE
    }

    enum Requester {
        CODE,
        MODEL
    }

    record ToolCall(Tool tool, Requester requestedBy) {}

    record SupportAnswer(
            String answer,
            UUID orderId,
            OrderStatus status,
            Author answeredBy,
            List<ToolCall> toolCalls,
            Facts facts) {}

    private static final List<ToolCall> ALWAYS =
            List.of(
                    new ToolCall(Tool.GET_ORDER, Requester.CODE),
                    new ToolCall(Tool.GET_ARRIVAL, Requester.CODE),
                    new ToolCall(Tool.GET_DELAY, Requester.CODE),
                    new ToolCall(Tool.GET_PAYMENT, Requester.CODE));

    private final OrderQuestions orders;
    private final FactReader reader;
    private final AnswerWriter writer;
    private final boolean hasFixedText;

    SupportService(
            OrderQuestions orders,
            FactReader reader,
            AnswerWriter writer,
            SupportProperties settings) {
        this.orders = orders;
        this.reader = reader;
        this.writer = writer;
        this.hasFixedText = settings.hasFixedText();
    }

    SupportAnswer ask(Caller caller, String text, UUID orderIdOrNull) {
        long start = System.nanoTime();
        Question question = new Question(text);
        if (question.isEmpty()) {
            throw ApiException.invalidField("question", "must contain something to read");
        }
        Optional<UUID> orderId = findOrder(caller, question, orderIdOrNull);
        if (orderId.isEmpty()) {
            return new SupportAnswer(
                    FixedText.NO_ORDERS, null, null, Author.TEMPLATE, List.of(), null);
        }
        Facts facts =
                reader.read(caller, orderId.get())
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        // From here on no database connection is held: a model may take seconds.
        Draft draft = writer.write(caller, orderId.get(), question, facts);
        long millis = (System.nanoTime() - start) / 1_000_000;
        if (draft.text() != null) {
            log.info("Order {}: {} answered in {} ms", orderId.get(), draft.author(), millis);
            return answer(orderId.get(), draft.text(), Author.MODEL, draft);
        }
        log.info(
                "Order {}: {} after {} ms, {}",
                orderId.get(),
                hasFixedText ? "fixed text" : "no answer",
                millis,
                draft.problem());
        if (!hasFixedText) {
            throw new ApiException(ErrorCode.AI_UNAVAILABLE);
        }
        return answer(orderId.get(), FixedText.answer(draft.facts()), Author.TEMPLATE, draft);
    }

    /** Empty only for a customer without orders. */
    private Optional<UUID> findOrder(Caller caller, Question question, UUID orderIdOrNull) {
        Optional<UUID> named = Optional.ofNullable(orderIdOrNull).or(question::orderId);
        if (named.isPresent()) {
            return named;
        }
        if (caller.role() != Role.CUSTOMER) {
            throw ApiException.invalidField(
                    "order_id", "is required, because only customers have an order of their own");
        }
        return orders.newestOf(caller.id());
    }

    private static SupportAnswer answer(UUID orderId, String text, Author author, Draft draft) {
        List<ToolCall> calls = new ArrayList<>(ALWAYS);
        if (draft.extraToolOrNull() != null) {
            calls.add(new ToolCall(draft.extraToolOrNull(), Requester.MODEL));
        }
        return new SupportAnswer(
                text,
                orderId,
                draft.facts().order().status(),
                author,
                List.copyOf(calls),
                draft.facts());
    }
}
