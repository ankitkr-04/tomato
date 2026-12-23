package com.indiaai.tomato.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** The body of every error response (RFC 9457 with a stable {@code code}). See SPEC-0001. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Problem(
        String type,
        String title,
        int status,
        String detail,
        String code,
        List<FieldProblem> errors) {

    public record FieldProblem(String field, String message) {}

    public static Problem of(ErrorCode code) {
        return of(code, null);
    }

    static Problem of(ErrorCode code, List<FieldProblem> errors) {
        return new Problem(
                "about:blank",
                code.status().getReasonPhrase(),
                code.status().value(),
                code.detail(),
                code.name(),
                errors);
    }
}
