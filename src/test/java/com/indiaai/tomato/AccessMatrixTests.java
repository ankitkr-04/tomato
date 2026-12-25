package com.indiaai.tomato;

import static com.indiaai.tomato.auth.Role.ADMIN;
import static com.indiaai.tomato.auth.Role.CUSTOMER;
import static com.indiaai.tomato.auth.Role.RESTAURANT;
import static com.indiaai.tomato.auth.Role.RIDER;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.auth.Role;
import com.indiaai.tomato.testing.ApiTest;
import com.indiaai.tomato.testing.TestUsers;
import com.indiaai.tomato.testing.TestUsers.User;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@ApiTest
class AccessMatrixTests {

    /**
     * Routes for logged-in callers, with the roles that may use them. A new endpoint must be added
     * here.
     */
    private static final Map<String, Set<Role>> PROTECTED =
            Map.ofEntries(
                    entry("GET /api/me", EnumSet.allOf(Role.class)),
                    entry("POST /api/users", EnumSet.of(ADMIN)),
                    entry("POST /api/orders", EnumSet.of(CUSTOMER)),
                    entry("GET /api/orders/{id}", EnumSet.allOf(Role.class)),
                    entry("POST /api/orders/{id}/status", EnumSet.allOf(Role.class)),
                    entry("GET /api/orders/{id}/track", EnumSet.of(CUSTOMER, RESTAURANT, ADMIN)),
                    entry("POST /api/riders/{id}/location", EnumSet.of(RIDER)),
                    entry("GET /api/riders/{id}/offers", EnumSet.of(RIDER, ADMIN)),
                    entry("POST /api/support/ask", EnumSet.allOf(Role.class)),
                    entry("GET /api/support/delays", EnumSet.of(ADMIN)),
                    entry("GET /api/dispatch/surge", EnumSet.of(ADMIN)),
                    entry("POST /api/riders/{id}/offers/{offerId}/accept", EnumSet.of(RIDER)));

    private static final Set<String> OPEN =
            Set.of(
                    "POST /api/auth/login",
                    "POST /api/eval/actors",
                    "GET /docs",
                    "GET /v3/api-docs");

    /** Open for everyone, but useless without a signature. {@code PaymentTests} has the details. */
    private static final String SIGNED = "POST /api/payments/webhook";

    /** Other registrations of springdoc, and the error page that only forwarded failures reach. */
    private static final Set<String> NOT_ENDPOINTS =
            Set.of("ANY /error", "GET /v3/api-docs.yaml", "GET /v3/api-docs/swagger-config");

    @Autowired private RequestMappingHandlerMapping requestMappingHandlerMapping;
    @Autowired private RestTestClient client;
    @Autowired private TestUsers users;

    @Test
    void everyRegisteredRouteIsListed() {
        Set<String> registered = new TreeSet<>();
        requestMappingHandlerMapping
                .getHandlerMethods()
                .keySet()
                .forEach(route -> {
                    Set<RequestMethod> methods = route.getMethodsCondition().getMethods();
                    for (String path : route.getPatternValues()) {
                        if (methods.isEmpty()) {
                            registered.add("ANY " + path);
                        }
                        methods.forEach(method -> registered.add(method + " " + path));
                    }
                });

        Set<String> listed = new TreeSet<>(PROTECTED.keySet());
        listed.addAll(OPEN);
        listed.add(SIGNED);
        listed.addAll(NOT_ENDPOINTS);
        assertThat(registered).isEqualTo(listed);
    }

    @Test
    void protectedRoutesRefuseCallersWithoutToken() {
        PROTECTED
                .keySet()
                .forEach(route -> assertThat(status(route, null)).as(route).isEqualTo(401));
    }

    @Test
    void eachRoleReachesExactlyItsRoutes() {
        Map<Role, User> callers = new TreeMap<>();
        for (Role role : Set.of(CUSTOMER, RESTAURANT, RIDER, ADMIN)) {
            callers.put(role, users.create(role));
        }
        PROTECTED.forEach((route, allowed) ->
                callers.forEach((role, caller) -> {
                    int status = status(route, caller.token(), caller.id());
                    if (allowed.contains(role)) {
                        assertThat(status).as(route + " as " + role).isNotIn(401, 403);
                    } else {
                        assertThat(status).as(route + " as " + role).isEqualTo(403);
                    }
                }));
    }

    @Test
    void openRoutesNeedNoTokenAndIgnoreABrokenOne() {
        for (String route : OPEN) {
            assertThat(status(route, null)).as(route).isNotIn(401, 403, 404);
            assertThat(status(route, "expired-or-broken")).as(route).isNotIn(401, 403, 404);
        }
    }

    private int status(String route, String token) {
        return status(route, token, UUID.randomUUID());
    }

    /**
     * An empty JSON object is enough: access is decided before the body is read. The first ID in
     * the path is the caller's own, because riders may use no other.
     */
    private int status(String route, String token, UUID id) {
        String[] parts = route.split(" ", 2);
        RestTestClient.RequestBodySpec request =
                client.method(HttpMethod.valueOf(parts[0]))
                        .uri(
                                parts[1].replace("{id}", id.toString())
                                        .replace("{offerId}", UUID.randomUUID().toString()));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (parts[0].equals("POST")) {
            request.contentType(MediaType.APPLICATION_JSON).body("{}");
        }
        return request.exchange().returnResult().getStatus().value();
    }
}
