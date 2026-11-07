package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 20, F1/F3: concurrent writers of the same users row on the real test database. Each test
 * holds the row in one thread (latches decide the interleaving) and checks that the other writer
 * waits, and that no change is silently undone. Commits: the facades/services under test run
 * outside any test transaction.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class UserWriteConcurrencyTest {

    private static final String PIN = "482915";
    private static final String NEW_PIN = "730264";

    @Autowired RegistrationService registrationService;
    @Autowired AdminUserService adminUserService;
    @Autowired PinService pinService;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    void adminLockWaitsForAnotherWriterOfTheRowAndBothChangesSurvive() throws Exception {
        UUID target = register("Target").userId();
        UUID admin = admin();
        CountDownLatch rowHeld = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        // Another writer (think: a PIN change) holds the row and changes pin_hash.
        Future<?> holder = pool.submit(() -> new TransactionTemplate(txManager).executeWithoutResult(s -> {
            User u = users.findByIdForUpdate(target).orElseThrow();
            u.setPinHash(passwordEncoder.encode(PIN));
            rowHeld.countDown();
            await(release);
        }));
        assertThat(rowHeld.await(10, TimeUnit.SECONDS)).isTrue();

        Future<?> lock = pool.submit(() -> adminUserService.setStatus(admin, target, UserStatus.LOCKED, "fraud", key()));
        Thread.sleep(500);
        assertThat(lock.isDone()).as("the admin lock must wait for the row (FOR UPDATE)").isFalse();

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
        lock.get(10, TimeUnit.SECONDS);

        User after = users.findById(target).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(UserStatus.LOCKED);                 // the lock is there...
        assertThat(passwordEncoder.matches(PIN, after.getPinHash())).isTrue();      // ...and so is the PIN
    }

    @Test
    void pinChangeQueuedBehindAnAdminLockIsRefusedAndTheLockStays() throws Exception {
        UUID target = register("Pin owner").userId();
        pinService.setPin(target, null, PIN);
        CountDownLatch rowHeld = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        // The admin's transaction locks the row and sets LOCKED, not committed yet.
        Future<?> adminTx = pool.submit(() -> new TransactionTemplate(txManager).executeWithoutResult(s -> {
            users.findByIdForUpdate(target).orElseThrow().setStatus(UserStatus.LOCKED);
            rowHeld.countDown();
            await(release);
        }));
        assertThat(rowHeld.await(10, TimeUnit.SECONDS)).isTrue();

        // The user still reads ACTIVE + the old PIN (committed state), verifies, hashes, then hits the row lock.
        Future<?> change = pool.submit(() -> pinService.setPin(target, PIN, NEW_PIN));
        Thread.sleep(1500);
        assertThat(change.isDone()).as("the PIN write must wait for the admin's row lock").isFalse();

        release.countDown();
        adminTx.get(10, TimeUnit.SECONDS);
        assertThatThrownBy(() -> change.get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_NOT_ACTIVE);

        User after = users.findById(target).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(UserStatus.LOCKED);                  // not restored to ACTIVE
        assertThat(passwordEncoder.matches(PIN, after.getPinHash())).isTrue();       // not changed either
    }

    /** @DynamicUpdate: a writer holding an OLD copy of the row writes only the column it changed. */
    @Test
    void staleCopyDoesNotOverwriteColumnsItDidNotChange() {
        UUID target = register("Stale").userId();
        String pinHash = passwordEncoder.encode(PIN);

        new TransactionTemplate(txManager).executeWithoutResult(outer -> {
            User stale = users.findById(target).orElseThrow();   // pin_hash NULL in this copy
            TransactionTemplate other = new TransactionTemplate(txManager);
            other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            Integer written = other.execute(s -> users.updatePinHashIfUnchanged(target, null, pinHash));
            assertThat(written).isEqualTo(1);
            stale.setRole(UserRole.MERCHANT);
        });

        User after = users.findById(target).orElseThrow();
        assertThat(after.getRole()).isEqualTo(UserRole.MERCHANT);
        assertThat(after.getPinHash()).isEqualTo(pinHash);   // before the fix: rewritten to NULL
    }

    // ------------------------------------------------------------------ helpers

    private UUID admin() {
        UUID id = register("Admin").userId();
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", id);
        return id;
    }

    private RegisterResponse register(String name) {
        String phone = "05" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
