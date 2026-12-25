package com.indiaai.tomato.common;

import com.indiaai.tomato.common.Problem.FieldProblem;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every exception that reaches Spring MVC into a {@link Problem}. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final Pattern UPPER_CASE = Pattern.compile("([A-Z])");

    @ExceptionHandler
    ResponseEntity<Object> handleExpected(ApiException exception) {
        HttpHeaders headers = new HttpHeaders();
        Duration wait = exception.retryAfterOrNull();
        if (wait != null) {
            // Rounded up, or a client that waits exactly this long would come too early.
            headers.set(
                    HttpHeaders.RETRY_AFTER,
                    String.valueOf(wait.plusNanos(999_999_999).toSeconds()));
        }
        return respond(exception.problem(), headers);
    }

    @ExceptionHandler
    ResponseEntity<Object> handleDatabaseFailure(DataAccessException exception) {
        return SqlState.isLockFailure(exception)
                ? handleExpected(new ApiException(ErrorCode.BUSY))
                : handleUnexpected(exception);
    }

    /**
     * All connections are in use, or the database is down. Nothing has been done yet, so the caller
     * may safely repeat the request. A connection that breaks later stays an unexpected failure,
     * because then nobody knows whether the change was saved.
     */
    @ExceptionHandler({
        CannotGetJdbcConnectionException.class,
        CannotCreateTransactionException.class
    })
    ResponseEntity<Object> handleNoConnection(Exception exception) {
        // Without the stack trace: during an outage this comes once for every request.
        log.warn(
                "No database connection: {}",
                NestedExceptionUtils.getMostSpecificCause(exception).getMessage());
        return handleExpected(new ApiException(ErrorCode.BUSY));
    }

    @ExceptionHandler
    ResponseEntity<Object> handleUnexpected(Exception exception) {
        log.error("Unexpected failure", exception);
        return respond(Problem.of(ErrorCode.INTERNAL_ERROR), new HttpHeaders());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<FieldProblem> errors =
                exception.getBindingResult().getFieldErrors().stream()
                        .map(error ->
                                new FieldProblem(
                                        jsonName(error.getField()), error.getDefaultMessage()))
                        .sorted(Comparator.comparing(FieldProblem::field))
                        .toList();
        return respond(Problem.of(ErrorCode.VALIDATION_FAILED, errors), headers);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        return respond(Problem.of(ErrorCode.MALFORMED_REQUEST), headers);
    }

    /**
     * All other framework exceptions end here. Their own messages may name internal classes, so
     * they are dropped.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        if (status.is5xxServerError()) {
            log.error("Request failed with status {}", status.value(), exception);
        }
        return respond(Problem.of(ErrorCode.forStatus(status.value())), headers);
    }

    private static ResponseEntity<Object> respond(Problem problem, HttpHeaders headers) {
        return ResponseEntity.status(problem.status())
                .headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    /** Validation reports Java names; the client sent snake_case. */
    private static String jsonName(String javaPath) {
        return UPPER_CASE.matcher(javaPath).replaceAll("_$1").toLowerCase(Locale.ROOT);
    }
}
