package com.indiaai.tomato.limits;

import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.common.ApiException;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Counts a request for the user of its token, before its body is read. Open routes have no user and
 * are never counted.
 */
class RateLimitInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RateLimitInterceptor.class);

    private final String name;
    private final RateLimiter limiter;

    RateLimitInterceptor(String name, RateLimiter limiter) {
        this.name = name;
        this.limiter = limiter;
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request, HttpServletResponse response, Object handler) {
        // The end of a tracking stream and an error page pass here again for the same request.
        if (request.getDispatcherType() == DispatcherType.REQUEST
                && request.getUserPrincipal() instanceof Authentication login
                && login.getPrincipal() instanceof Caller caller) {
            Duration wait = limiter.waitFor(caller.id());
            if (wait.isPositive()) {
                log.debug("Limit '{}' reached by {} {}", name, caller.role(), caller.id());
                throw ApiException.tooManyRequests(wait);
            }
        }
        return true;
    }
}
