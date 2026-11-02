package com.mockwallet.infrastructure.idempotency;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.RegistrationService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Real PostgreSQL; rows are committed so each DELETE batch runs in its own transaction. */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class IdempotencyKeyCleanupTest {

    @Autowired IdempotencyKeyCleaner cleaner;
    @Autowired IdempotencyKeyRepository repository;
    @Autowired RegistrationService registrationService;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;
    @Autowired ApplicationContext context;

    UUID userId;

    @BeforeEach
    void setUp() {
        String phone = "05" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        userId = registrationService.register(new RegisterRequest(phone, "secret123", null, "Cleanup")).userId();
    }

    @Test
    void expiredKeysAreDeletedAndLiveKeysStay() {
        List<String> expired = insertKeys(3, "now() - interval '1 hour'");
        List<String> live = insertKeys(2, "now() + interval '23 hours'");

        int deleted = cleaner.purgeExpired();

        assertThat(deleted).isGreaterThanOrEqualTo(3);
        expired.forEach(k -> assertThat(repository.findByUserIdAndIdempotencyKey(userId, k)).isEmpty());
        live.forEach(k -> assertThat(repository.findByUserIdAndIdempotencyKey(userId, k)).isPresent());
    }

    @Test
    void largeBacklogIsDeletedInSeveralSmallBatches() {
        List<String> expired = insertKeys(7, "now() - interval '2 days'");

        cleaner.purgeExpired(2); // 2 + 2 + 2 + 1 -> four short transactions

        expired.forEach(k -> assertThat(repository.findByUserIdAndIdempotencyKey(userId, k)).isEmpty());
    }

    /** Two "instances" clean at the same time: SKIP LOCKED makes them split the work, never both delete a row. */
    @Test
    void twoInstancesCleaningConcurrentlyNeitherBlockNorDoubleCount() throws Exception {
        insertKeys(60, "now() - interval '3 hours'");
        long expiredBefore = countExpired();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Callable<Integer> instance = () -> { go.await(); return cleaner.purgeExpired(5); };
            Future<Integer> a = pool.submit(instance);
            Future<Integer> b = pool.submit(instance);
            go.countDown();
            int byA = a.get(30, TimeUnit.SECONDS);
            int byB = b.get(30, TimeUnit.SECONDS);
            System.out.printf("concurrent cleanup: instance A deleted %d, instance B deleted %d (expired before: %d)%n",
                    byA, byB, expiredBefore);
            assertThat(byA + byB).isEqualTo(expiredBefore);
        } finally {
            pool.shutdownNow();
        }
        assertThat(countExpired()).isZero();
    }

    @Test
    void scheduledJobIsDisabledInTests() {
        assertThat(context.getBeansOfType(IdempotencyKeyCleanupJob.class)).isEmpty();
    }

    // ------------------------------------------------------------------ the real scheduler

    @Nested
    @SpringBootTest(properties = {
            "app.idempotency.cleanup.enabled=true",
            "app.idempotency.cleanup.initial-delay=PT0.2S",
            "app.idempotency.cleanup.fixed-delay=PT0.5S"})
    @ActiveProfiles("test")
    // Close this context right after: a cached context would keep its 0.5 s scheduler running
    // during other tests and delete their expired rows (flaky counts).
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    class WithSchedulerEnabled {

        @Test
        void theScheduledJobRemovesExpiredKeysByItself() throws Exception {
            List<String> expired = insertKeys(2, "now() - interval '1 hour'");
            for (int i = 0; i < 50 && repository.findByUserIdAndIdempotencyKey(userId, expired.get(1)).isPresent(); i++) {
                Thread.sleep(100);
            }
            expired.forEach(k -> assertThat(repository.findByUserIdAndIdempotencyKey(userId, k)).isEmpty());
        }
    }

    // ------------------------------------------------------------------ helpers

    private List<String> insertKeys(int n, String expiresAtSql) {
        List<String> keys = new ArrayList<>();
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            for (int i = 0; i < n; i++) {
                String key = "cleanup-" + UUID.randomUUID();
                em.createNativeQuery("""
                        INSERT INTO idempotency_keys (user_id, idempotency_key, request_hash, status, expires_at)
                        VALUES (:u, :k, :h, 'COMPLETED', %s)""".formatted(expiresAtSql))
                        .setParameter("u", userId).setParameter("k", key).setParameter("h", "a".repeat(64))
                        .executeUpdate();
                keys.add(key);
            }
        });
        return keys;
    }

    private long countExpired() {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM idempotency_keys WHERE expires_at < now()")
                .getSingleResult()).longValue();
    }
}
