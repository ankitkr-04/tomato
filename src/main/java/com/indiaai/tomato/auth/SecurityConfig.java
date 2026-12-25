package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.PublicRoutes;
import com.indiaai.tomato.common.PublicRoutes.Route;
import jakarta.servlet.DispatcherType;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** Every route needs a login unless it is in the list of public routes. See SPEC-0001. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
class SecurityConfig {

    // Written out here: this module must not depend on the modules that own them, because they
    // depend on it.
    private static final String EVALUATION_HOOK = "/api/eval/actors";
    private static final String ORDERS = "/api/orders";
    private static final String TRACK_ORDER = "/api/orders/*/track";
    private static final String RIDER_LOCATION = "/api/riders/*/location";
    private static final String RIDER_OFFERS = "/api/riders/*/offers";
    private static final String ACCEPT_OFFER = "/api/riders/*/offers/*/accept";
    private static final String SURGE = "/api/dispatch/surge";
    private static final String SUPPORT_DELAYS = "/api/support/delays";
    private static final String PAYMENT_WEBHOOK = "/api/payments/webhook";

    @Bean
    PublicRoutes publicRoutes(@Value("${tomato.evaluation.enabled}") boolean evaluationEnabled) {
        List<Route> routes = new ArrayList<>();
        routes.add(new Route(HttpMethod.POST, AuthController.LOGIN_PATH));
        // Signed by the provider instead, see SPEC-0006.
        routes.add(new Route(HttpMethod.POST, PAYMENT_WEBHOOK));
        routes.add(new Route(HttpMethod.GET, "/actuator/health"));
        routes.add(new Route(HttpMethod.GET, "/"));
        routes.add(new Route(HttpMethod.GET, "/docs"));
        routes.add(new Route(HttpMethod.GET, "/swagger-ui/**"));
        routes.add(new Route(HttpMethod.GET, "/v3/api-docs/**"));
        if (evaluationEnabled) {
            routes.add(new Route(HttpMethod.POST, EVALUATION_HOOK));
        }
        return new PublicRoutes(List.copyOf(routes));
    }

    /**
     * Open routes have their own chain that ignores tokens. In the chain below, an expired token
     * would be refused even on the login route, although that is where its owner gets a new one.
     */
    @Bean
    @Order(1)
    SecurityFilterChain publicChain(HttpSecurity http, PublicRoutes open) throws Exception {
        List<RequestMatcher> matchers =
                open.routes().stream()
                        .<RequestMatcher>map(route ->
                                PathPatternRequestMatcher.withDefaults()
                                        .matcher(route.method(), route.pattern()))
                        .toList();
        return stateless(http)
                .securityMatcher(new OrRequestMatcher(matchers))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain protectedChain(HttpSecurity http, RefusalHandler refusals)
            throws Exception {
        return stateless(http)
                .authorizeHttpRequests(requests ->
                        requests
                                // The original request was checked already. Without this, its error
                                // would turn into a 401.
                                .dispatcherTypeMatchers(DispatcherType.ERROR)
                                .permitAll()
                                .requestMatchers(HttpMethod.POST, UserController.PATH)
                                .hasRole(Role.ADMIN.name())
                                .requestMatchers(HttpMethod.GET, SUPPORT_DELAYS, SURGE)
                                .hasRole(Role.ADMIN.name())
                                .requestMatchers(HttpMethod.POST, ORDERS)
                                .hasRole(Role.CUSTOMER.name())
                                .requestMatchers(HttpMethod.GET, TRACK_ORDER)
                                .hasAnyRole(
                                        Role.CUSTOMER.name(),
                                        Role.RESTAURANT.name(),
                                        Role.ADMIN.name())
                                .requestMatchers(HttpMethod.POST, RIDER_LOCATION, ACCEPT_OFFER)
                                .hasRole(Role.RIDER.name())
                                .requestMatchers(HttpMethod.GET, RIDER_OFFERS)
                                .hasAnyRole(Role.RIDER.name(), Role.ADMIN.name())
                                .anyRequest()
                                .authenticated())
                .oauth2ResourceServer(server ->
                        server.jwt(jwt ->
                                        jwt.jwtAuthenticationConverter(CallerAuthentication::from))
                                .authenticationEntryPoint(refusals)
                                .accessDeniedHandler(refusals))
                .exceptionHandling(handling ->
                        handling.authenticationEntryPoint(refusals).accessDeniedHandler(refusals))
                .build();
    }

    /**
     * Tokens travel in a header that browsers never add by themselves, so CSRF protection has
     * nothing to protect.
     */
    private static HttpSecurity stateless(HttpSecurity http) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    }
}
