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
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.PropertyNamingStrategies;

/**
 * Adds what all endpoints share, so that controllers carry no documentation annotations: the bearer
 * token and the common error responses.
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
                                        "Order dispatch and live tracking. Every error has the Problem format."))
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
        if (operation.getRequestBody() != null) {
            addError(
                    operation,
                    ErrorCode.VALIDATION_FAILED,
                    "The body is malformed or breaks a rule");
        }
        if (!isPublic) {
            operation.addSecurityItem(new SecurityRequirement().addList(BEARER));
            addError(
                    operation,
                    ErrorCode.UNAUTHENTICATED,
                    "The token is missing, invalid or expired");
            addError(operation, ErrorCode.FORBIDDEN, "The caller's role may not do this");
        }
    }

    private static void addError(Operation operation, ErrorCode code, String description) {
        Schema<?> problem = new Schema<>().$ref("#/components/schemas/Problem");
        operation
                .getResponses()
                .addApiResponse(
                        String.valueOf(code.status().value()),
                        new ApiResponse()
                                .description(description)
                                .content(
                                        new Content()
                                                .addMediaType(
                                                        APPLICATION_PROBLEM_JSON_VALUE,
                                                        new MediaType().schema(problem))));
    }
}
