package com.mockwallet.infrastructure.actuator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 21: the actuator exposes the health PROBES only, anonymously, with the status and nothing
 * else. Every other endpoint (env with config values, heapdump with secrets in memory, beans,
 * mappings...) must not exist, not even for an ADMIN token.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class ActuatorExposureTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwtService;

    @Test
    void livenessAndReadinessAreAnonymousAndShowOnlyTheStatus() throws Exception {
        for (String probe : List.of("/actuator/health/liveness", "/actuator/health/readiness")) {
            String body = mvc.perform(get(probe)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode node = json.readTree(body);
            assertThat(node.path("status").asText()).as(probe).isEqualTo("UP");
            assertThat(node.size()).as(probe + " must not list components or details: " + body).isEqualTo(1);
        }
    }

    @Test
    void overallHealthShowsNoComponentsEvenWhenSomethingIsDown() throws Exception {
        // No RabbitMQ in plain tests: the overall status may be DOWN (503), but it never says why.
        String body = mvc.perform(get("/actuator/health")).andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(body);
        assertThat(node.has("status")).isTrue();
        // Only the status and the names of the probe groups: no component, version or error message.
        assertThat(node.fieldNames()).toIterable().as(body).isSubsetOf("status", "groups");
        assertThat(body).doesNotContain("rabbit", "\"db\"", "redis", "diskSpace", "details", "components");
    }

    @Test
    void noOtherEndpointExistsEvenForAnAdmin() throws Exception {
        String admin = "Bearer " + jwtService.issue(UUID.randomUUID(), "ADMIN").token();
        for (String path : List.of("/actuator", "/actuator/env", "/actuator/beans", "/actuator/heapdump",
                "/actuator/info", "/actuator/mappings", "/actuator/configprops", "/actuator/loggers")) {
            int anonymous = mvc.perform(get(path)).andReturn().getResponse().getStatus();
            assertThat(anonymous).as("anonymous " + path).isEqualTo(401);
            int withToken = mvc.perform(get(path).header("Authorization", admin)).andReturn().getResponse().getStatus();
            assertThat(withToken).as("admin " + path).isEqualTo(404);
        }
    }

    /** springdoc is OFF outside the dev profile: no spec (it maps every endpoint) and no Swagger UI. */
    @Test
    void theOpenApiSpecAndSwaggerUiDoNotExistOutsideTheDevProfile() throws Exception {
        String admin = "Bearer " + jwtService.issue(UUID.randomUUID(), "ADMIN").token();
        for (String path : List.of("/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui.html",
                "/swagger-ui/index.html")) {
            assertThat(mvc.perform(get(path)).andReturn().getResponse().getStatus()).as("anonymous " + path).isEqualTo(401);
            assertThat(mvc.perform(get(path).header("Authorization", admin)).andReturn().getResponse().getStatus())
                    .as("admin " + path).isEqualTo(404);
        }
    }
}
