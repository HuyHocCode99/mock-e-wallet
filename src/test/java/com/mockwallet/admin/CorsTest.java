package com.mockwallet.admin;

import com.mockwallet.infrastructure.security.CorsProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.cors.allowed-origins=http://localhost:5173, https://admin.mockwallet.test")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class CorsTest {

    @Autowired MockMvc mvc;

    @Test
    void preflightFromAnAllowedOriginSucceedsWithoutAToken() throws Exception {
        mvc.perform(options("/api/v1/transfers")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type,x-idempotency-key"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Headers", containsStringIgnoringCase("x-idempotency-key")))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
    }

    @Test
    void preflightFromAnUnknownOriginIsRejected() throws Exception {
        mvc.perform(options("/api/v1/transfers")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void wildcardOrMalformedOriginsAreRefusedAtStartup() {
        assertThatThrownBy(() -> new CorsProperties("*")).hasMessageContaining("'*' is not allowed");
        assertThatThrownBy(() -> new CorsProperties("http://ok.test,https://*.evil.test")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CorsProperties("https://app.test/path")).hasMessageContaining("without a path");
    }
}
