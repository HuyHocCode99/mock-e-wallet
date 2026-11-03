package com.mockwallet.infrastructure.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Full filter chain + real DB (mock_ewallet_test). Each test rolls back. */
// Rate limits raised here: these tests do many wrong logins on purpose (e.g. timing).
// Rate limiting itself is covered by RateLimitIntegrationTest.
@SpringBootTest(properties = {
        "app.rate-limit.login.max-failures-per-phone-ip=1000",
        "app.rate-limit.login.max-failures-per-phone=1000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class SecurityIntegrationTest {

    static final String PASSWORD = "secret123";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired JwtService jwtService;
    @Autowired JwtProperties jwtProperties;

    String phone;

    @BeforeEach
    void registerUser() {
        phone = "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        registrationService.register(new RegisterRequest(phone, PASSWORD, null, "Test User"));
    }

    private ResultActions login(String phone, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, password)));
    }

    private String tokenFor(String phone) throws Exception {
        String body = login(phone, PASSWORD).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).at("/data/accessToken").asText();
    }

    private ResultActions setPin(String authorization, String newPin) throws Exception {
        var req = post("/api/v1/auth/pin").contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPin\":\"%s\"}".formatted(newPin));
        if (authorization != null) {
            req.header("Authorization", authorization);
        }
        return mvc.perform(req);
    }

    // ------------------------------------------------------------------ login

    @Test
    void loginWithCorrectPasswordReturnsBearerTokenThatWorks() throws Exception {
        login(phone, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.greaterThan(890), org.hamcrest.Matchers.lessThanOrEqualTo(900))));

        String token = tokenFor(phone);
        User u = users.findByPhone(phone).orElseThrow();
        assertThat(jwtService.parse(token).userId()).isEqualTo(u.getId());

        setPin("Bearer " + token, "482915").andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("PIN updated"));
        assertThat(users.findByPhone(phone).orElseThrow().getPinHash()).startsWith("$2a$");
    }

    @Test
    void loginAcceptsPlus84Form() throws Exception {
        login("+84" + phone.substring(1), PASSWORD).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndUnknownPhoneGiveIdenticalResponses() throws Exception {
        String wrongPw = login(phone, "wrongPass1").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String unknown = login("0399999999", "wrongPass1").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        assertThat(unknown).isEqualTo(wrongPw);
        assertThat(json.readTree(wrongPw).get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void unknownPhoneTakesAboutAsLongAsWrongPassword() throws Exception {
        login("0399999999", "x1234567"); // warm up
        long wrong = 0, unknown = 0;
        for (int i = 0; i < 5; i++) {
            long t0 = System.nanoTime();
            login(phone, "wrongPass1");
            long t1 = System.nanoTime();
            login("0399999998", "wrongPass1");
            long t2 = System.nanoTime();
            wrong += t1 - t0;
            unknown += t2 - t1;
        }
        System.out.printf("login timing: wrong password %d ms, unknown phone %d ms (avg)%n",
                wrong / 5_000_000, unknown / 5_000_000);
        // Without the dummy hash, "unknown" would be ~1 ms vs ~50 ms. Loose bound to avoid flakiness.
        assertThat((double) unknown / wrong).isGreaterThan(0.5);
    }

    @Test
    void lockedUserWithCorrectPasswordIsRefused() throws Exception {
        User u = users.findByPhone(phone).orElseThrow();
        u.setStatus(UserStatus.LOCKED);
        users.flush();

        login(phone, PASSWORD).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_ACTIVE"));
        // wrong password on a locked account still says only "invalid credentials"
        login(phone, "wrongPass1").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    // ------------------------------------------------------------------ 401

    @Test
    void noTokenGives401Json() throws Exception {
        setPin(null, "482915")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void expiredTokenGives401TokenExpired() throws Exception {
        User u = users.findByPhone(phone).orElseThrow();
        String expired = Jwts.builder().issuer("mock-e-wallet").subject(u.getId().toString()).claim("role", "USER")
                .issuedAt(Date.from(Instant.now().minusSeconds(1800)))
                .expiration(Date.from(Instant.now().minusSeconds(1)))
                .signWith(Keys.hmacShaKeyFor(jwtProperties.secretBytes()), Jwts.SIG.HS256).compact();

        setPin("Bearer " + expired, "482915").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void forgedTokenGives401TokenInvalid() throws Exception {
        String forged = Jwts.builder().issuer("mock-e-wallet").subject(UUID.randomUUID().toString())
                .claim("role", "ADMIN").expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(Keys.hmacShaKeyFor(new byte[32]), Jwts.SIG.HS256).compact();

        setPin("Bearer " + forged, "482915").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
        setPin("Bearer garbage", "482915").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    void staleTokenDoesNotBlockPublicLogin() throws Exception {
        mvc.perform(post("/api/v1/auth/login").header("Authorization", "Bearer garbage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, PASSWORD)))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ 403 / roles

    @Test
    void userCallingAdminGets403Json() throws Exception {
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + tokenFor(phone)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void adminPassesAllSecurityLayersOnAdminPaths() throws Exception {
        // Layer 3 checks the database: the token must belong to a real, ACTIVE admin.
        User u = users.findByPhone(phone).orElseThrow();
        u.setRole(com.mockwallet.auth.entity.UserRole.ADMIN);
        users.flush();
        String adminToken = jwtService.issue(u.getId(), "ADMIN").token();
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        // An ADMIN token for an id that is not an admin in the database (e.g. demoted) is refused.
        String strangerAdminToken = jwtService.issue(UUID.randomUUID(), "ADMIN").token();
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + strangerAdminToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void pinEndpointValidatesBodyAndRejectsWeakPin() throws Exception {
        String bearer = "Bearer " + tokenFor(phone);
        setPin(bearer, "12ab56").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        setPin(bearer, "123456").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WEAK_PIN"));
    }
}
