package com.mockwallet.auth.controller;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.exception.DuplicateUserException;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.repository.WalletRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real PostgreSQL (mock_ewallet_test), real Spring Security filter chain, real BCrypt.
 * Testcontainers is not used: Docker is not installed on the dev machine.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class AuthRegistrationIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired WalletRepository wallets;
    @Autowired EntityManager em;

    private static String randomPhone() {
        return "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    private static String body(String phone, String password, String extraJson) {
        return """
               {"phone":"%s","password":"%s","fullName":"Nguyen Van A"%s}
               """.formatted(phone, password, extraJson);
    }

    @Test
    @Transactional
    void registerCreatesUserAndEmptyVndWalletAndIgnoresClientRole() throws Exception {
        String phone = randomPhone();
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(body(phone, "secret123", ",\"role\":\"ADMIN\"")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.phone").value(phone))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.currency").value("VND"))
                .andExpect(jsonPath("$.data.walletId").isNotEmpty())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());

        em.flush();
        em.clear();
        User u = users.findByPhone(phone).orElseThrow();
        assertThat(u.getRole()).isEqualTo(UserRole.USER);
        assertThat(u.getPasswordHash()).startsWith("$2a$10$").doesNotContain("secret123");
        Wallet w = wallets.findByUserIdAndCurrency(u.getId(), "VND").orElseThrow();
        assertThat(w.getBalance()).isEqualByComparingTo("0");
    }

    @Test
    @Transactional
    void duplicatePhoneReturns409EvenWhenWrittenAsPlus84() throws Exception {
        String phone = randomPhone();
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(body(phone, "secret123", ""))).andExpect(status().isCreated());

        String plus84 = "+84" + phone.substring(1);
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(body(plus84, "secret123", "")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHONE_ALREADY_EXISTS"));
    }

    @Test
    void invalidInputReturns400WithFieldErrors() throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                 {"phone":"0123","password":"short","email":"not-an-email","fullName":" "}
                                 """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.phone").exists())
                .andExpect(jsonPath("$.errors.password").exists())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.fullName").exists());
    }

    @Test
    void passwordWithoutDigitIsRejected() throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(body(randomPhone(), "onlyletters", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void otherEndpointsStillRequireAuthentication() throws Exception {
        mvc.perform(post("/api/v1/transfers").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 20 simultaneous registrations with one phone: exactly 1 user and 1 wallet survive. Commits data. */
    @Test
    void concurrentRegistrationsWithSamePhoneCreateExactlyOneUser() throws Exception {
        String phone = randomPhone();
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return registrationService.register(new RegisterRequest(phone, "secret123", null, "Race"));
                }));
            }
            start.countDown();

            int ok = 0;
            List<Throwable> failures = new ArrayList<>();
            for (Future<?> f : futures) {
                try {
                    f.get(60, TimeUnit.SECONDS);
                    ok++;
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }

            assertThat(ok).isEqualTo(1);
            assertThat(failures).hasSize(n - 1).allMatch(t -> t instanceof DuplicateUserException);
            User u = users.findByPhone(phone).orElseThrow();
            assertThat(wallets.findByUserIdAndCurrency(u.getId(), "VND")).isPresent();
        } finally {
            pool.shutdownNow();
        }
    }
}
