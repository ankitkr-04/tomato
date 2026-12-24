package com.indiaai.tomato.payments;

import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.orders.OrderPayments;
import com.indiaai.tomato.orders.OrderPayments.LockedOrder;
import com.indiaai.tomato.payments.PaymentRepository.Insertion;
import com.indiaai.tomato.payments.PaymentRepository.Payment;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class PaymentService {

    private static final String PAYMENT_SUCCEEDED = "payment.succeeded";
    private static final Pattern EVENT_ID = Pattern.compile("\\P{Cntrl}{1,200}");

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    /** The data stays unread, because other types of events may have any. */
    private record Event(String id, String type, JsonNode data) {}

    private record PaymentData(UUID orderId, BigDecimal amount) {}

    private final WebhookSignature signatures;
    private final PaymentRepository payments;
    private final OrderPayments orders;
    private final TransactionTemplate transaction;
    private final JsonMapper jsonMapper;

    PaymentService(
            WebhookSignature signatures,
            PaymentRepository payments,
            OrderPayments orders,
            TransactionTemplate transaction,
            JsonMapper jsonMapper) {
        this.signatures = signatures;
        this.payments = payments;
        this.orders = orders;
        this.transaction = transaction;
        this.jsonMapper = jsonMapper;
    }

    /** Nothing in the body is looked at before its signature is right. */
    PaymentResult receive(String signatureHeaderOrNull, byte[] body) {
        String signature = signatures.verify(signatureHeaderOrNull, body);
        Event event = readEvent(body);
        if (!PAYMENT_SUCCEEDED.equals(event.type())) {
            log.info("Payment event {}: {}", event.id(), PaymentResult.IGNORED);
            return PaymentResult.IGNORED;
        }
        PaymentData data = readPayment(event.data());
        Payment payment = new Payment(event.id(), data.orderId(), data.amount(), signature);
        try {
            PaymentResult result = transaction.execute(_ -> apply(payment));
            log.info("Payment event {} for order {}: {}", event.id(), data.orderId(), result);
            return result;
        } catch (ApiException refusal) {
            log.warn(
                    "Payment event {} for order {} refused: {}",
                    event.id(),
                    data.orderId(),
                    refusal.problem().code());
            throw refusal;
        }
    }

    /**
     * The order is locked first, as in every other flow (DOM-0003), so a payment and a cancellation
     * of the same order run one after the other.
     */
    private PaymentResult apply(Payment payment) {
        UUID orderId = payment.orderId();
        LockedOrder order =
                orders.lock(orderId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (payment.amount().compareTo(order.total()) != 0) {
            throw new ApiException(ErrorCode.AMOUNT_MISMATCH);
        }
        PaymentResult result = PaymentRules.firstTime(order.status(), payments.isPaid(orderId));
        Insertion insertion = payments.insertOrFind(payment, result);
        if (!insertion.created()) {
            return PaymentRules.repeated(insertion.sameOrder(), insertion.sameSignature());
        }
        if (result == PaymentResult.ACCEPTED) {
            orders.accept(orderId);
        } else if (result == PaymentResult.REFUND_DUE) {
            orders.markRefundDue(orderId);
        }
        return result;
    }

    private Event readEvent(byte[] body) {
        Event event;
        try {
            event = jsonMapper.readValue(body, Event.class);
        } catch (JacksonException exception) {
            throw new ApiException(ErrorCode.MALFORMED_REQUEST);
        }
        if (event == null) {
            throw new ApiException(ErrorCode.MALFORMED_REQUEST);
        }
        if (event.id() == null || !EVENT_ID.matcher(event.id()).matches()) {
            throw ApiException.invalidField(
                    "id", "is required, with 1 to 200 characters and no control characters");
        }
        if (event.type() == null) {
            throw ApiException.invalidField("type", "is required");
        }
        return event;
    }

    private PaymentData readPayment(JsonNode dataOrNull) {
        if (dataOrNull == null || dataOrNull.isNull()) {
            throw ApiException.invalidField("data", "is required");
        }
        PaymentData data;
        try {
            data = jsonMapper.treeToValue(dataOrNull, PaymentData.class);
        } catch (JacksonException exception) {
            throw new ApiException(ErrorCode.MALFORMED_REQUEST);
        }
        if (data.orderId() == null) {
            throw ApiException.invalidField("data.order_id", "is required");
        }
        if (data.amount() == null) {
            throw ApiException.invalidField("data.amount", "is required");
        }
        return data;
    }
}
