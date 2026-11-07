package com.mockwallet.infrastructure.ratelimit;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import com.mockwallet.infrastructure.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real Redis (local redis-server, database 1, flushed before each test) + real PostgreSQL.
 * Windows/locks are shortened to 2 s so "after the TTL you may try again" is testable.
 */
@SpringBootTest(properties = {
        "app.rate-limit.login.max-failures-per-phone-ip=5",
        "app.rate-limit.login.max-failures-per-phone=8",
        "app.rate-limit.login.window=2s",
        "app.rate-limit.pin.max-failures=5",
        "app.rate-limit.pin.lock=2s"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class RateLimitIntegrationTest {

    static final String PASSWORD = "secret123";
    static final String PIN = "482915";

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired RegistrationService registrationService;
    @Autowired PinService pinService;
    @Autowired JwtService jwtService;

    RegisterResponse user;

    @BeforeEach
    void setUp() {
        Objects.requireNonNull(redis.getConnectionFactory()).getConnection().serverCommands().flushDb();
        String phone = "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        user = registrationService.register(new RegisterRequest(phone, PASSWORD, null, "Rate Limit"));
        pinService.setPin(user.userId(), null, PIN);
    }

    private ResultActions login(String phone, String password, String ip) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .with(r -> { r.setRemoteAddr(ip); return r; })
                .content("{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, password)));
    }

    // ------------------------------------------------------------------ login

    @Test
    void fiveWrongPasswordsBlockTheSixthAttemptWith429AndRetryAfter() throws Exception {
        for (int i = 0; i < 5; i++) {
            login(user.phone(), "wrongPass1", "10.0.0.1").andExpect(status().isUnauthorized());
        }
        // Even the CORRECT password is refused while locked: the attacker learns nothing.
        login(user.phone(), PASSWORD, "10.0.0.1")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
    }

    @Test
    void afterTheWindowExpiresTheUserCanLogInAgain() throws Exception {
        for (int i = 0; i < 5; i++) {
            login(user.phone(), "wrongPass1", "10.0.0.1");
        }
        login(user.phone(), PASSWORD, "10.0.0.1").andExpect(status().isTooManyRequests());

        Thread.sleep(2_300);

        login(user.phone(), PASSWORD, "10.0.0.1").andExpect(status().isOk());
    }

    @Test
    void attackerOnAnotherIpDoesNotLockTheOwnerOut() throws Exception {
        for (int i = 0; i < 5; i++) {
            login(user.phone(), "wrongPass1", "6.6.6.6");
        }
        login(user.phone(), PASSWORD, "6.6.6.6").andExpect(status().isTooManyRequests());
        login(user.phone(), PASSWORD, "10.0.0.1").andExpect(status().isOk()); // owner's own IP
    }

    @Test
    void guessesSpreadOverManyIpsHitThePerPhoneLimit() throws Exception {
        // per-phone limit is 8 in this test: 4 + 4 failures from two IPs
        for (int i = 0; i < 4; i++) {
            login(user.phone(), "wrongPass1", "6.6.6.1");
            login(user.phone(), "wrongPass1", "6.6.6.2");
        }
        login(user.phone(), PASSWORD, "6.6.6.3").andExpect(status().isTooManyRequests());
    }

    @Test
    void unknownPhonesAreLimitedTheSameWay() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("0399999990", "wrongPass1", "10.0.0.1").andExpect(status().isUnauthorized());
        }
        login("0399999990", "wrongPass1", "10.0.0.1").andExpect(status().isTooManyRequests());
    }

    @Test
    void counterKeyGetsItsTtlAtomicallyAndHoldsNoPhoneNumber() throws Exception {
        login(user.phone(), "wrongPass1", "10.0.0.1");
        var keys = redis.keys("rl:login:*");
        assertThat(keys).hasSize(2).allSatisfy(k -> {
            assertThat(k).doesNotContain(user.phone());
            assertThat(redis.getExpire(k)).isPositive(); // never a key without TTL
        });
    }

    // ------------------------------------------------------------------ PIN

    @Test
    void fiveWrongPinsLockPinChecksEvenForTheCorrectPin() {
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> pinService.verify(user.userId(), "730264"))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_PIN);
        }
        assertThatThrownBy(() -> pinService.verify(user.userId(), PIN))
                .isInstanceOf(RetryableBusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
    }

    /**
     * Task 20, F2: 20 wrong PINs at the same time. Attempts are counted BEFORE BCrypt, so exactly
     * 5 are checked (INVALID_PIN) and 15 refused at once (TOO_MANY_ATTEMPTS). Before the fix all 20
     * read "0 failures" and were all checked.
     */
    @Test
    void parallelWrongPinsAreCheckedAtMostFiveTimes() throws Exception {
        java.util.List<ErrorCode> codes = inParallel(20, () -> pinService.verify(user.userId(), "730264"));

        assertThat(codes).filteredOn(ErrorCode.INVALID_PIN::equals).hasSize(5);
        assertThat(codes).filteredOn(ErrorCode.TOO_MANY_ATTEMPTS::equals).hasSize(15);
        assertThatThrownBy(() -> pinService.verify(user.userId(), PIN))   // even the right PIN waits now
                .extracting("errorCode").isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
    }

    @Test
    void correctPinResetsTheCounter() {
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> pinService.verify(user.userId(), "730264"));
        }
        pinService.verify(user.userId(), PIN); // resets
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> pinService.verify(user.userId(), "730264"))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_PIN); // not locked: count restarted
        }
        pinService.verify(user.userId(), PIN);
    }

    @Test
    void pinLockExpiresAfterTheLockPeriod() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> pinService.verify(user.userId(), "730264"));
        }
        assertThatThrownBy(() -> pinService.verify(user.userId(), PIN)).isInstanceOf(RetryableBusinessException.class);
        Thread.sleep(2_300);
        pinService.verify(user.userId(), PIN);
    }

    @Test
    void changePinEndpointSharesTheLockAndReturns429OverHttp() throws Exception {
        String bearer = "Bearer " + jwtService.issue(user.userId(), "USER").token();
        String wrongChange = "{\"currentPin\":\"730264\",\"newPin\":\"591736\"}";
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/auth/pin").header("Authorization", bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(wrongChange))
                    .andExpect(status().isForbidden());
        }
        // Transfers are now locked too (same counter)
        mvc.perform(post("/api/v1/transfers").header("Authorization", bearer)
                        .header("X-Idempotency-Key", "k-" + System.nanoTime())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receiverPhone\":\"0912345678\",\"amount\":1,\"pin\":\"%s\"}".formatted(PIN)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    /** Runs the call n times at once (one start signal) and returns the error code of each (null = success). */
    private static java.util.List<ErrorCode> inParallel(int n, Runnable call) throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try {
            java.util.List<java.util.concurrent.Future<ErrorCode>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        call.run();
                        return null;
                    } catch (com.mockwallet.infrastructure.exception.BusinessException e) {
                        return e.getErrorCode();
                    }
                }));
            }
            start.countDown();
            java.util.List<ErrorCode> codes = new java.util.ArrayList<>();
            for (java.util.concurrent.Future<ErrorCode> f : futures) {
                codes.add(f.get(60, java.util.concurrent.TimeUnit.SECONDS));
            }
            return codes;
        } finally {
            pool.shutdownNow();
        }
    }
}
