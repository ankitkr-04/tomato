package com.indiaai.tomato.common;

import com.indiaai.tomato.common.Problem.FieldProblem;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;

/** An expected failure that the caller should see. */
public class ApiException extends RuntimeException {

    private static final Duration SHORTLY = Duration.ofSeconds(1);

    private final transient Problem problem;
    private final Duration retryAfterOrNull;

    public ApiException(ErrorCode code) {
        this(Problem.of(code), isTemporary(code) ? SHORTLY : null);
    }

    private ApiException(Problem problem, Duration retryAfterOrNull) {
        super(problem.detail());
        this.problem = problem;
        this.retryAfterOrNull = retryAfterOrNull;
    }

    public static ApiException tooManyRequests(Duration retryAfter) {
        return new ApiException(Problem.of(ErrorCode.TOO_MANY_REQUESTS), retryAfter);
    }

    private static boolean isTemporary(ErrorCode code) {
        return code.status() == HttpStatus.SERVICE_UNAVAILABLE;
    }

    /** For rules that involve several fields and so cannot be an annotation on one of them. */
    public static ApiException invalidField(String jsonField, String message) {
        return new ApiException(
                Problem.of(
                        ErrorCode.VALIDATION_FAILED, List.of(new FieldProblem(jsonField, message))),
                null);
    }

    public Problem problem() {
        return problem;
    }

    /** Null when repeating the same request cannot help. */
    Duration retryAfterOrNull() {
        return retryAfterOrNull;
    }
}
