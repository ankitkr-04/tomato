package com.indiaai.tomato.common;

import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.PropertyNamingStrategies;

/**
 * Adds the bearer token and the error responses, so that controllers carry no documentation
 * annotations.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    private static final String BEARER = "bearer";

    @Bean
    OpenAPI apiDescription() {
        return new OpenAPI()
                .info(
                        new Info()
                                .title("Tomato Live")
                                .version("v1")
                                .description(
                                        "Order dispatch and live tracking. Every error has the Problem format. Not listed for each endpoint:"
                                                + " 405, 406, 413, 415 and 500."))
                .components(
                        new Components()
                                .addSecuritySchemes(
                                        BEARER,
                                        new SecurityScheme()
                                                .type(SecurityScheme.Type.HTTP)
                                                .scheme(BEARER)
                                                .bearerFormat("JWT")));
    }

    /**
     * The generator has its own JSON settings and would show {@code expiresAt} where the API sends
     * expires_at.
     */
    @Bean
    ModelResolver snakeCaseModels() {
        return new ModelResolver(
                Json.mapper()
                        .rebuild()
                        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                        .build());
    }

    @Bean
    OperationCustomizer ownRefusals() {
        return (operation, method) -> {
            Refusals refusals = method.getMethodAnnotation(Refusals.class);
            if (refusals != null) {
                Arrays.stream(refusals.value())
                        .collect(Collectors.groupingBy(ErrorCode::status))
                        .forEach((status, codes) -> addError(operation, status, textOf(codes)));
            }
            return operation;
        };
    }

    private static String textOf(List<ErrorCode> codes) {
        return codes.stream()
                .map(code -> "`" + code + "`: " + code.detail())
                .collect(Collectors.joining(" "));
    }

    @Bean
    OpenApiCustomizer sharedResponses(PublicRoutes publicRoutes) {
        return api -> {
            ModelConverters.getInstance()
                    .readAll(Problem.class)
                    .forEach(api.getComponents()::addSchemas);
            api.getPaths()
                    .forEach((path, item) ->
                            item.readOperationsMap()
                                    .forEach((method, operation) ->
                                            describe(
                                                    operation,
                                                    publicRoutes.contains(
                                                            HttpMethod.valueOf(method.name()),
                                                            path))));
        };
    }

    private static void describe(Operation operation, boolean isPublic) {
        if (takesInput(operation)) {
            addError(
                    operation,
                    HttpStatus.BAD_REQUEST,
                    "The body or an ID is malformed or breaks a rule");
            addError(
                    operation,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Busy. Nothing was changed, repeat after the seconds in `Retry-After`");
        }
        if (!isPublic) {
            operation.addSecurityItem(new SecurityRequirement().addList(BEARER));
            addError(
                    operation, HttpStatus.UNAUTHORIZED, "The token is missing, invalid or expired");
            addTooManyRequests(operation);
        }
        ApiResponses sorted = new ApiResponses();
        new TreeMap<>(operation.getResponses()).forEach(sorted::addApiResponse);
        operation.setResponses(sorted);
    }

    /**
     * Every user has a limit, and an endpoint can have an error of its own with the same status.
     */
    private static void addTooManyRequests(Operation operation) {
        String shared = textOf(List.of(ErrorCode.TOO_MANY_REQUESTS));
        ApiResponse own =
                operation.getResponses().get(String.valueOf(HttpStatus.TOO_MANY_REQUESTS.value()));
        addError(
                operation,
                HttpStatus.TOO_MANY_REQUESTS,
                own == null ? shared : own.getDescription() + " " + shared);
    }

    /** Endpoints without input answer from the token alone, or name BUSY themselves. */
    private static boolean takesInput(Operation operation) {
        return operation.getRequestBody() != null
                || (operation.getParameters() != null
                        && operation.getParameters().stream()
                                .anyMatch(parameter -> "path".equals(parameter.getIn())));
    }

    private static void addError(Operation operation, HttpStatus status, String description) {
        Schema<?> problem = new Schema<>().$ref("#/components/schemas/Problem");
        operation
                .getResponses()
                .addApiResponse(
                        String.valueOf(status.value()),
                        new ApiResponse()
                                .description(description)
                                .content(
                                        new Content()
                                                .addMediaType(
                                                        APPLICATION_PROBLEM_JSON_VALUE,
                                                        new MediaType().schema(problem))));
    }
}
