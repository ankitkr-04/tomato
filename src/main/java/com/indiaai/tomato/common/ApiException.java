package com.indiaai.tomato.common;

import com.indiaai.tomato.common.Problem.FieldProblem;
import java.util.List;

/** An expected failure that the caller should see. */
public class ApiException extends RuntimeException {

    private final transient Problem problem;

    public ApiException(ErrorCode code) {
        this(Problem.of(code));
    }

    private ApiException(Problem problem) {
        super(problem.detail());
        this.problem = problem;
    }

    /** For rules that involve several fields and so cannot be an annotation on one of them. */
    public static ApiException invalidField(String jsonField, String message) {
        return new ApiException(
                Problem.of(
                        ErrorCode.VALIDATION_FAILED,
                        List.of(new FieldProblem(jsonField, message))));
    }

    public Problem problem() {
        return problem;
    }
}
