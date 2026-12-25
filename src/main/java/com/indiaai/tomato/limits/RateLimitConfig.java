package com.indiaai.tomato.limits;

import com.indiaai.tomato.limits.RateLimitProperties.Limit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Says which routes have which limit. See SPEC-0009. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimitProperties.class)
class RateLimitConfig implements WebMvcConfigurer {

    // Written out here, so that the support module does not have to open its controller.
    private static final String ASK_SUPPORT = "/api/support/ask";

    private final RateLimitProperties limits;

    RateLimitConfig(RateLimitProperties limits) {
        this.limits = limits;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        add(registry, "user", limits.user(), "/**");
        add(registry, "question", limits.question(), ASK_SUPPORT);
    }

    private static void add(InterceptorRegistry registry, String name, Limit limit, String routes) {
        if (!limit.isOff()) {
            RateLimiter limiter = new RateLimiter(limit, System::nanoTime);
            registry.addInterceptor(new RateLimitInterceptor(name, limiter))
                    .addPathPatterns(routes);
        }
    }
}
