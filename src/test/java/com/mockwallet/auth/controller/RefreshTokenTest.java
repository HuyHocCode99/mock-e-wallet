package com.mockwallet.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Refresh tokens end to end (45-day plan, day 8): rotation, reuse detection, logout, logout-all,
 * admin lock, expiry. Commits to mock_ewallet_test; time is moved by editing revoked_at/expires_at.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class RefreshTokenTest {

    private static final String PASSWORD = "secret123";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RegistrationService registrationService;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    RegisterResponse user;

    record Tokens(String access, String refresh) {
    }

    @BeforeEach
    void setUp() {
        Objects.requireNonNull(redis.getConnectionFactory()).getConnection().serverCommands().flushDb();   // login limiter
        String phone = "05" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        user = registrationService.register(new RegisterRequest(phone, PASSWORD, null, "Refresh"));
    }

    @Test
    void loginReturnsAPairAndRefreshRotatesIt() throws Exception {
        Tokens first = login();
        assertThat(first.refresh()).hasSizeGreaterThanOrEqualTo(43);

        Tokens second = tokens(refresh(first.refresh()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store"))));
        assertThat(second.refresh()).isNotEqualTo(first.refresh());
        assertThat(jwtService.parse(second.access()).userId()).isEqualTo(user.userId());
        // The old one is single-use; the new one works.
        refresh(first.refresh()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("REFRESH_TOKEN_INVALID"));
        refresh(second.refresh()).andExpect(status().isOk());
    }

    @Test
    void onlyTheHashIsStored() throws Exception {
        Tokens t = login();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Integer.class, t.refresh()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND length(token_hash) = 64",
                Integer.class, user.userId())).isEqualTo(1);
    }

    @Test
    void reuseRightAfterRotationIsRefusedWithoutKillingTheSession() throws Exception {
        Tokens first = login();
        Tokens second = tokens(refresh(first.refresh()).andExpect(status().isOk()));

        refresh(first.refresh()).andExpect(status().isUnauthorized());   // e.g. a retry whose response was lost
        refresh(second.refresh()).andExpect(status().isOk());            // the session survives
    }

    @Test
    void reuseAfterTheGracePeriodRevokesTheWholeFamily() throws Exception {
        Tokens first = login();
        Tokens second = tokens(refresh(first.refresh()).andExpect(status().isOk()));
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() - interval '1 minute' WHERE user_id = ? AND revoke_reason = 'ROTATED'",
                user.userId());

        refresh(first.refresh()).andExpect(status().isUnauthorized());   // a stolen copy shows up later
        refresh(second.refresh()).andExpect(status().isUnauthorized())   // ...so the owner's token dies too
                .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_INVALID"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoke_reason = 'REUSE'",
                Integer.class, user.userId())).isEqualTo(1);
    }

    @Test
    void expiredRefreshTokenAsksToLogInAgain() throws Exception {
        Tokens t = login();
        jdbc.update("UPDATE refresh_tokens SET created_at = now() - interval '9 days', expires_at = now() - interval '1 second' WHERE user_id = ?",
                user.userId());
        refresh(t.refresh()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("REFRESH_TOKEN_EXPIRED"));
    }

    @Test
    void logoutRevokesThisDeviceOnlyAndLogoutAllRevokesEverything() throws Exception {
        Tokens phone = login();
        Tokens laptop = login();

        post("/api/v1/auth/logout", Map.of("refreshToken", phone.refresh()), null).andExpect(status().isOk());
        refresh(phone.refresh()).andExpect(status().isUnauthorized());
        Tokens laptop2 = tokens(refresh(laptop.refresh()).andExpect(status().isOk()));   // other device unaffected

        post("/api/v1/auth/logout-all", Map.of(), laptop2.access()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revokedSessions").value(1));
        refresh(laptop2.refresh()).andExpect(status().isUnauthorized());
        // Logout of an unknown token reveals nothing.
        post("/api/v1/auth/logout", Map.of("refreshToken", "unknown-token"), null).andExpect(status().isOk());
        // logout-all needs an access token.
        post("/api/v1/auth/logout-all", Map.of(), null).andExpect(status().isUnauthorized());
    }

    @Test
    void anAdminLockRevokesEveryRefreshTokenOfTheUser() throws Exception {
        Tokens t = login();
        RegisterResponse admin = registrationService.register(new RegisterRequest(
                "05" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L)), PASSWORD, null, "Admin"));
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.userId());

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/admin/users/{id}/lock", user.userId())
                        .header("Authorization", "Bearer " + jwtService.issue(admin.userId(), "ADMIN").token())
                        .header("X-Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk());

        refresh(t.refresh()).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM refresh_tokens WHERE user_id = ?", String.class, user.userId()))
                .isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void theNewAccessTokenCarriesTheRoleFromTheDatabase() throws Exception {
        Tokens t = login();
        jdbc.update("UPDATE users SET role = 'MERCHANT' WHERE id = ?", user.userId());
        Tokens after = tokens(refresh(t.refresh()).andExpect(status().isOk()));
        assertThat(jwtService.parse(after.access()).role()).isEqualTo("MERCHANT");
    }

    @Test
    void twoParallelRefreshesWithTheSameTokenGiveExactlyOneNewPair() throws Exception {
        Tokens t = login();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return refresh(t.refresh()).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> f : futures) {
                statuses.add(f.get(20, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).containsExactlyInAnyOrder(200, 401);
        // The loser was within the grace period: the winner's session is intact.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                Integer.class, user.userId())).isEqualTo(1);
    }

    // ------------------------------------------------------------------ helpers

    private Tokens login() throws Exception {
        return tokens(post("/api/v1/auth/login", Map.of("phone", user.phone(), "password", PASSWORD), null)
                .andExpect(status().isOk()));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return post("/api/v1/auth/refresh", Map.of("refreshToken", refreshToken), null);
    }

    private ResultActions post(String path, Object body, String accessToken) throws Exception {
        var request = MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (accessToken != null) {
            request.header("Authorization", "Bearer " + accessToken);
        }
        return mvc.perform(request);
    }

    private Tokens tokens(ResultActions result) throws Exception {
        JsonNode data = json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
        return new Tokens(data.path("accessToken").asText(), data.path("refreshToken").asText());
    }
}
