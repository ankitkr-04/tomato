package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.ProblemWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * Answers 401 and 403 in the common error format. Security refuses a request before Spring MVC
 * runs, so the exception handler for controllers never sees it.
 */
@Component
class RefusalHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(RefusalHandler.class);

    private final ProblemWriter problems;

    RefusalHandler(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException refusal)
            throws IOException {
        log.info("Unauthenticated {} request: {}", request.getMethod(), reason(refusal));
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        problems.write(response, ErrorCode.UNAUTHENTICATED);
    }

    @Override
    public void handle(
            HttpServletRequest request, HttpServletResponse response, AccessDeniedException refusal)
            throws IOException {
        problems.write(response, ErrorCode.FORBIDDEN);
    }

    /**
     * Messages about unreadable tokens can quote parts of the token, so only failed claim checks
     * are spelled out.
     */
    private static String reason(AuthenticationException refusal) {
        if (refusal.getCause() instanceof JwtValidationException invalid) {
            return invalid.getErrors().stream()
                    .map(OAuth2Error::getDescription)
                    .toList()
                    .toString();
        }
        return refusal.getCause() == null
                ? "no usable token"
                : "unreadable or wrongly signed token";
    }
}
