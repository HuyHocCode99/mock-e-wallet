package com.mockwallet.infrastructure.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.common.response.ApiData;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.SecurityConfig;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.REPLAYED_HEADER;

/**
 * OpenAPI 3 contract generated from the controllers by springdoc. Served only when
 * springdoc.api-docs.enabled=true (dev profile); production exposes neither the spec nor Swagger UI.
 * The committed copy is docs/openapi.json, kept in sync by OpenApiContractTest.
 */
@Configuration
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
public class OpenApiConfig {

    static final String BEARER = "bearerAuth";

    static {
        // Money is a JSON string everywhere (@JsonFormat(shape = STRING)), never a float.
        SpringDocUtils.getConfig().replaceWithSchema(BigDecimal.class, new StringSchema()
                .format("decimal").pattern("^-?\\d+(\\.\\d{1,4})?$").example("150000.0000"));
        SpringDocUtils.getConfig().replaceWithSchema(JsonNode.class, new ObjectSchema());
    }

    /** Models referenced by @ApiData, added to components once the paths are built. */
    @SuppressWarnings("rawtypes")
    private final Map<String, Schema> apiDataSchemas = new ConcurrentHashMap<>();

    @Bean
    public OpenAPI mockWalletOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Mock E-Wallet API")
                        .version("v1")
                        .description("""
                                Learning project, no real money.
                                - Success: ApiResponse {code, message, data}. Errors: application/problem+json \
                                with a stable `code` and, for validation, `errors` (field -> message).
                                - Money is a string with up to 4 decimals (NUMERIC(19,4)), never a JSON number.
                                - Every money-moving or admin write needs `X-Idempotency-Key`; a replay returns \
                                the stored status and body with `X-Idempotency-Replayed: true`.
                                - Access token: JWT, 15 minutes. Renew it with POST /api/v1/auth/refresh \
                                (single-use refresh token, rotated on every call)."""))
                .servers(List.of(new Server().url("http://localhost:8080").description("Local development")))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access token from /api/v1/auth/login or /api/v1/auth/refresh")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }

    /** Idempotent writes return ResponseEntity&lt;JsonNode&gt;: document the real body from @ApiData. */
    @Bean
    public OperationCustomizer idempotentWriteResponses() {
        return (operation, handlerMethod) -> {
            ApiData apiData = handlerMethod.getMethodAnnotation(ApiData.class);
            if (apiData == null) {
                return operation;
            }
            Schema<?> data = new ObjectSchema();
            if (apiData.value() != Object.class) {
                String name = ModelConverters.getInstance().read(apiData.value()).keySet().iterator().next();
                apiDataSchemas.putAll(ModelConverters.getInstance().readAll(apiData.value()));
                data = new Schema<>().$ref(name);
            }
            Schema<?> envelope = new ObjectSchema()
                    .addProperty("code", new StringSchema().example("SUCCESS"))
                    .addProperty("message", new StringSchema())
                    .addProperty("data", data);
            ApiResponse success = new ApiResponse()
                    .description((apiData.status() == 201 ? "Created" : "OK")
                            + ". A retry with the same key returns this same status and body.")
                    .content(new Content().addMediaType("application/json", new MediaType().schema(envelope)))
                    .addHeaderObject(REPLAYED_HEADER, new Header()
                            .description("\"true\" when this is the stored response of an earlier request with the same key")
                            .schema(new StringSchema()._enum(List.of("true"))));
            operation.setResponses(new ApiResponses().addApiResponse(String.valueOf(apiData.status()), success));
            return operation;
        };
    }

    /**
     * Last pass: the @ApiData models, the problem+json error response on every operation, and no
     * token for the endpoints SecurityConfig lets through anonymously.
     */
    @Bean
    public OpenApiCustomizer contractFinishing() {
        Set<String> publicPaths = Set.of(SecurityConfig.PUBLIC_POST_ENDPOINTS);
        return api -> {
            Components components = api.getComponents();
            apiDataSchemas.forEach((name, schema) -> {
                if (components.getSchemas() == null || !components.getSchemas().containsKey(name)) {
                    components.addSchemas(name, schema);
                }
            });
            components.addSchemas("Problem", problemSchema());
            components.addResponses("Problem", new ApiResponse()
                    .description("RFC 9457 problem details; `code` is the stable error code (see ErrorCode)")
                    .content(new Content().addMediaType("application/problem+json",
                            new MediaType().schema(new Schema<>().$ref("Problem")))));
            api.getPaths().forEach((path, item) -> item.readOperations().forEach(op -> {
                op.getResponses().addApiResponse("4XX", new ApiResponse().$ref("Problem"));
                op.getResponses().addApiResponse("5XX", new ApiResponse().$ref("Problem"));
            }));
            api.getPaths().forEach((path, item) -> {
                if (publicPaths.contains(path) && item.getPost() != null) {
                    item.getPost().setSecurity(List.of());
                }
            });
        };
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema()
                .addProperty("type", new StringSchema().format("uri"))
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema().description("Human-readable; never SQL, table names or balances"))
                .addProperty("instance", new StringSchema().format("uri"))
                .addProperty("code", new StringSchema()._enum(Arrays.stream(ErrorCode.values()).map(Enum::name).toList())
                        .example("INSUFFICIENT_FUNDS")
                        .description("Stable machine-readable code; meaning and client action: docs/api.md"))
                .addProperty("errors", new ObjectSchema()
                        .additionalProperties(new StringSchema())
                        .description("Validation errors: field -> message"))
                .required(List.of("status", "code"));
    }
}
