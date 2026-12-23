package com.indiaai.tomato.common;

import java.util.List;
import org.springframework.http.HttpMethod;

/** The routes that need no login. There is one list, in the security configuration. */
public record PublicRoutes(List<Route> routes) {

    public record Route(HttpMethod method, String pattern) {}

    boolean contains(HttpMethod method, String path) {
        return routes.contains(new Route(method, path));
    }
}
