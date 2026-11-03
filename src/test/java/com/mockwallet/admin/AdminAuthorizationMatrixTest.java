package com.mockwallet.admin;

import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.function.Supplier;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Every admin endpoint x every non-admin caller. Rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class AdminAuthorizationMatrixTest {

    @Autowired MockMvc mvc;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;

    RegisterResponse user, merchant, demoted, admin;
    // Suppliers: a request builder is mutable (headers accumulate), so build a fresh one per call.
    List<Supplier<MockHttpServletRequestBuilder>> endpoints;

    @BeforeEach
    void setUp() {
        user = AdminTestSupport.register(registrationService, "09", "User");
        merchant = AdminTestSupport.withRole(AdminTestSupport.register(registrationService, "09", "Merchant"), UserRole.MERCHANT, users);
        demoted = AdminTestSupport.register(registrationService, "09", "Ex admin");   // DB role USER
        admin = AdminTestSupport.withRole(AdminTestSupport.register(registrationService, "09", "Admin"), UserRole.ADMIN, users);
        String u = user.userId().toString();
        String w = user.walletId().toString();
        String tx = UUID.randomUUID().toString();
        endpoints = List.of(
                () -> get("/api/v1/admin/users"),
                () -> get("/api/v1/admin/users/" + u),
                () -> post("/api/v1/admin/users/" + u + "/lock"),
                () -> post("/api/v1/admin/users/" + u + "/unlock"),
                () -> get("/api/v1/admin/wallets/" + w),
                () -> post("/api/v1/admin/wallets/" + w + "/freeze"),
                () -> post("/api/v1/admin/wallets/" + w + "/unfreeze"),
                () -> get("/api/v1/admin/transactions"),
                () -> get("/api/v1/admin/transactions/stats"),
                () -> get("/api/v1/admin/transactions/" + tx),
                () -> post("/api/v1/admin/transactions/" + tx + "/reverse").content("{\"reason\":\"x\"}"),
                () -> get("/api/v1/admin/reconciliation"));
    }

    private static MockHttpServletRequestBuilder get(String url) {
        return request(HttpMethod.GET, url);
    }

    private static MockHttpServletRequestBuilder post(String url) {
        return request(HttpMethod.POST, url).header("X-Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON);
    }

    private int status(MockHttpServletRequestBuilder req, String authorization) throws Exception {
        if (authorization != null) req.header("Authorization", authorization);
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }

    private int status(Supplier<MockHttpServletRequestBuilder> req, String authorization) throws Exception {
        return status(req.get(), authorization);
    }

    @Test
    void userMerchantAndDemotedAdminGet403OnEveryAdminEndpoint() throws Exception {
        for (Supplier<MockHttpServletRequestBuilder> e : endpoints) {
            assertThat(status(e, AdminTestSupport.bearer(jwt, user, "USER"))).as("USER " + e.get()).isEqualTo(403);
            assertThat(status(e, AdminTestSupport.bearer(jwt, merchant, "MERCHANT"))).as("MERCHANT " + e.get()).isEqualTo(403);
            // JWT still says ADMIN (issued before a demotion), the database says USER: layer 3 refuses.
            assertThat(status(e, AdminTestSupport.bearer(jwt, demoted, "ADMIN"))).as("demoted " + e.get()).isEqualTo(403);
            assertThat(status(e, null)).as("anonymous " + e.get()).isEqualTo(401);
        }
    }

    @Test
    void realAdminPassesSecurityOnEveryEndpoint() throws Exception {
        for (Supplier<MockHttpServletRequestBuilder> e : endpoints) {
            assertThat(status(e, AdminTestSupport.bearer(jwt, admin, "ADMIN"))).as("ADMIN " + e.get()).isNotIn(401, 403);
        }
    }

    @Test
    void thereIsNoEndpointThatEditsABalance() throws Exception {
        String w = "/api/v1/admin/wallets/" + user.walletId();
        String a = AdminTestSupport.bearer(jwt, admin, "ADMIN");
        for (HttpMethod m : List.of(HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.POST)) {
            assertThat(status(request(m, w + "/balance").contentType(MediaType.APPLICATION_JSON).content("{\"balance\":1}"), a))
                    .as(m + " /balance").isIn(404, 405);
        }
        assertThat(status(request(HttpMethod.PUT, w).contentType(MediaType.APPLICATION_JSON).content("{\"balance\":1}"), a))
                .isIn(404, 405);
    }
}
