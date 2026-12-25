package com.indiaai.tomato.common;

import org.springframework.http.HttpStatus;

/** Stable codes for programs that read our errors. Renaming one breaks clients. */
public enum ErrorCode {
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "The request could not be read."),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "The request is not valid."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "A valid bearer token is required."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "The username or password is wrong."),
    INVALID_SIGNATURE(HttpStatus.UNAUTHORIZED, "The signature is missing, wrong or too old."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "You may not do this."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This method is not supported here."),
    NOT_ACCEPTABLE(
            HttpStatus.NOT_ACCEPTABLE, "None of the accepted response formats is available."),
    USERNAME_TAKEN(HttpStatus.CONFLICT, "This username is already in use."),
    ILLEGAL_TRANSITION(
            HttpStatus.CONFLICT, "The order cannot change from its current status to this one."),
    ORDER_NOT_PAID(HttpStatus.CONFLICT, "The order is accepted once it has been paid."),
    EVENT_REPLAYED(HttpStatus.CONFLICT, "This request was received before."),
    EVENT_ID_REUSED(HttpStatus.CONFLICT, "This event ID belongs to the payment of another order."),
    OFFER_EXPIRED(HttpStatus.CONFLICT, "The time to accept this offer is over."),
    OFFER_UNAVAILABLE(HttpStatus.CONFLICT, "This offer is no longer available."),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request body is too large."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send the body as application/json."),
    IDEMPOTENCY_KEY_REUSED(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "This Idempotency-Key was already used for a different request."),
    AMOUNT_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "The amount is not the total of the order."),
    TOO_MANY_REQUESTS(
            HttpStatus.TOO_MANY_REQUESTS,
            "You are sending too many requests. Wait for the seconds in Retry-After."),
    TOO_MANY_STREAMS(
            HttpStatus.TOO_MANY_REQUESTS, "You have too many open streams. Close one first."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
    AI_UNAVAILABLE(
            HttpStatus.SERVICE_UNAVAILABLE,
            "No AI answer is available now, and the fixed text is switched off."),
    BUSY(HttpStatus.SERVICE_UNAVAILABLE, "The server is busy. Try again shortly.");

    private final HttpStatus status;
    private final String detail;

    ErrorCode(HttpStatus status, String detail) {
        this.status = status;
        this.detail = detail;
    }

    public HttpStatus status() {
        return status;
    }

    public String detail() {
        return detail;
    }

    /** The general code for a status that the web framework chose itself. */
    static ErrorCode forStatus(int status) {
        return switch (status) {
            case 401 -> UNAUTHENTICATED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status >= 400 && status < 500 ? MALFORMED_REQUEST : INTERNAL_ERROR;
        };
    }
}
