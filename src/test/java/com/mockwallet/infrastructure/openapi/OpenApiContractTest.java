package com.mockwallet.infrastructure.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * docs/openapi.json is the API contract handed to the mobile and admin-web clients. This test fails
 * when the controllers drift from it, so an API change is always a reviewed diff of that file.
 * After an intended change, regenerate it:
 * <pre>mvn test -Dtest=OpenApiContractTest -Dopenapi.write=true</pre>
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class OpenApiContractTest {

    private static final Path CONTRACT = Path.of("docs/openapi.json");
    private static final Set<String> WRITE_METHODS = Set.of("post", "put", "patch", "delete");
    /** Writes that deliberately take no X-Idempotency-Key (see CLAUDE.md). */
    private static final Set<String> NO_IDEMPOTENCY_KEY = Set.of(
            "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout",
            "/api/v1/auth/logout-all", "/api/v1/auth/pin", "/api/v1/otp/request",
            "/api/v1/wallet/qr/verify");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void generatedSpecMatchesTheCommittedContract() throws Exception {
        JsonNode generated = spec();
        if (Boolean.getBoolean("openapi.write")) {
            Files.writeString(CONTRACT, json.writerWithDefaultPrettyPrinter().writeValueAsString(generated) + "\n");
            return;
        }
        assertThat(CONTRACT).as("missing contract: run with -Dopenapi.write=true").exists();
        JsonNode committed = json.readTree(Files.readString(CONTRACT));
        if (!generated.equals(committed)) {
            Set<String> before = operations(committed);
            Set<String> after = operations(generated);
            Set<String> added = new TreeSet<>(after);
            added.removeAll(before);
            Set<String> removed = new TreeSet<>(before);
            removed.removeAll(after);
            throw new AssertionError("""
                    The API no longer matches docs/openapi.json (added: %s, removed: %s; otherwise a schema or \
                    parameter changed). Review the change, then regenerate the file:
                      mvn test -Dtest=OpenApiContractTest -Dopenapi.write=true""".formatted(added, removed));
        }
    }

    @Test
    void everyWriteDocumentsTheIdempotencyKeyExceptTheDeliberateExceptions() throws Exception {
        JsonNode paths = spec().path("paths");
        List<String> missing = new ArrayList<>();
        paths.fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(op -> {
            if (!WRITE_METHODS.contains(op.getKey()) || NO_IDEMPOTENCY_KEY.contains(path.getKey())) {
                return;
            }
            boolean hasHeader = false;
            for (JsonNode p : op.getValue().path("parameters")) {
                hasHeader |= "header".equals(p.path("in").asText()) && "X-Idempotency-Key".equals(p.path("name").asText())
                        && p.path("required").asBoolean();
            }
            if (!hasHeader) {
                missing.add(op.getKey().toUpperCase() + " " + path.getKey());
            }
        }));
        assertThat(missing).as("writes without a required X-Idempotency-Key header").isEmpty();
    }

    @Test
    void onlyTheAnonymousAuthEndpointsAreDocumentedWithoutAToken() throws Exception {
        JsonNode spec = spec();
        assertThat(spec.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        List<String> anonymous = new ArrayList<>();
        spec.path("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(op -> {
            JsonNode security = op.getValue().get("security");
            if (security != null && security.isEmpty()) {
                anonymous.add(op.getKey().toUpperCase() + " " + path.getKey());
            }
        }));
        assertThat(anonymous).containsExactlyInAnyOrder("POST /api/v1/auth/register", "POST /api/v1/auth/login",
                "POST /api/v1/auth/refresh", "POST /api/v1/auth/logout");
    }

    @Test
    void moneyIsAStringInTheContract() throws Exception {
        JsonNode schemas = spec().at("/components/schemas");
        assertThat(schemas.at("/TransferRequest/properties/amount/type").asText()).isEqualTo("string");
        assertThat(schemas.at("/WalletView/properties/balance/type").asText()).isEqualTo("string");
    }

    /** Every error code is in the contract (enum of Problem.code) AND explained in docs/api.md. */
    @Test
    void everyErrorCodeIsInTheContractAndDocumented() throws Exception {
        List<String> contract = new ArrayList<>();
        spec().at("/components/schemas/Problem/properties/code/enum").forEach(c -> contract.add(c.asText()));
        String apiDoc = Files.readString(Path.of("docs/api.md"));
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(contract).as("Problem.code enum").contains(code.name());
            assertThat(apiDoc).as("docs/api.md must explain " + code.name())
                    .contains("| `" + code.name() + "` | " + code.getHttpStatus().value() + " |");
        }
    }

    @Test
    void swaggerUiIsServedWhenEnabled() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    private JsonNode spec() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private static Set<String> operations(JsonNode spec) {
        Set<String> ops = new TreeSet<>();
        spec.path("paths").fields().forEachRemaining(path -> path.getValue().fieldNames()
                .forEachRemaining(method -> ops.add(method.toUpperCase() + " " + path.getKey())));
        return ops;
    }
}
