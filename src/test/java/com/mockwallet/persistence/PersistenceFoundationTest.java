package com.mockwallet.persistence;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.idempotency.IdempotencyKey;
import com.mockwallet.infrastructure.idempotency.IdempotencyKeyRepository;
import com.mockwallet.infrastructure.idempotency.IdempotencyStatus;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.entity.LedgerEntry;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.repository.WalletRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

/**
 * Runs against the real PostgreSQL from .env (skipped when DB_URL is not set).
 * Most tests roll back; the lock test commits a user + wallet and deletes them afterwards.
 * Will be moved to Testcontainers later.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class PersistenceFoundationTest {

    @Autowired UserRepository users;
    @Autowired WalletRepository wallets;
    @Autowired TransactionRepository transactions;
    @Autowired LedgerEntryRepository ledger;
    @Autowired IdempotencyKeyRepository idemKeys;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private User newUser() {
        return users.save(User.builder()
                .phone("09" + (System.nanoTime() % 100_000_000L))
                .fullName("Test").passwordHash("x").build());
    }

    @Test
    @Transactional
    void ledgerEntriesPersistBothTimestampsAndReconcile() {
        User u = newUser();
        Wallet w = wallets.save(Wallet.builder().userId(u.getId()).build());
        UUID cash = wallets.findAll().stream()
                .filter(x -> "SYSTEM_CASH".equals(x.getSystemCode())).findFirst().orElseThrow().getId();
        Transaction tx = transactions.save(Transaction.builder()
                .type(TransactionType.CASH_IN).amount(new BigDecimal("100"))
                .initiatedBy(u.getId()).destinationWalletId(w.getId()).build());

        ledger.saveAll(List.of(
                LedgerEntry.builder().transactionId(tx.getId()).walletId(cash).currency("VND")
                        .direction(EntryDirection.DEBIT).amount(new BigDecimal("100"))
                        .balanceAfter(new BigDecimal("-100")).build(),
                LedgerEntry.builder().transactionId(tx.getId()).walletId(w.getId()).currency("VND")
                        .direction(EntryDirection.CREDIT).amount(new BigDecimal("100"))
                        .balanceAfter(new BigDecimal("100")).build()));
        em.flush();
        em.clear();

        List<LedgerEntry> entries = ledger.findByTransactionId(tx.getId());
        assertThat(entries).hasSize(2).allSatisfy(e -> {
            assertThat(e.getCreatedAt()).isNotNull();
            assertThat(e.getUpdatedAt()).isEqualTo(e.getCreatedAt());
        });
        assertThat(ledger.computeBalance(w.getId())).isEqualByComparingTo("100");
        assertThat(ledger.computeBalance(UUID.randomUUID())).isEqualByComparingTo("0");
    }

    @Test
    @Transactional
    void idempotencyKeyClaimIsAtomicAndCompletionStoresJson() {
        User u = newUser();
        em.flush();
        String hash = "a".repeat(64);

        assertThat(idemKeys.insertIfAbsent(u.getId(), "key-1", hash, 86_400L)).isEqualTo(1);
        assertThat(idemKeys.insertIfAbsent(u.getId(), "key-1", hash, 86_400L)).isEqualTo(0);

        IdempotencyKey k = idemKeys.findByUserIdAndIdempotencyKey(u.getId(), "key-1").orElseThrow();
        assertThat(k.getStatus()).isEqualTo(IdempotencyStatus.IN_PROGRESS);
        assertThat(k.getExpiresAt()).isAfter(k.getCreatedAt());
        // expires_at = now() + ttlSeconds (app.idempotency.ttl), both from the database clock
        assertThat(java.time.Duration.between(k.getCreatedAt(), k.getExpiresAt())).isEqualTo(java.time.Duration.ofDays(1));

        int updated = idemKeys.markCompleted(u.getId(), "key-1", null, (short) 200,
                "{\"code\":\"SUCCESS\",\"data\":{\"amount\":\"100.0000\"}}");
        assertThat(updated).isEqualTo(1);
        // second completion is a no-op: no longer IN_PROGRESS
        assertThat(idemKeys.markCompleted(u.getId(), "key-1", null, (short) 200, "{}")).isEqualTo(0);

        IdempotencyKey done = idemKeys.findByUserIdAndIdempotencyKey(u.getId(), "key-1").orElseThrow();
        assertThat(done.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(done.getResponseStatus()).isEqualTo((short) 200);
        assertThat(done.getResponseBody().at("/data/amount").asText()).isEqualTo("100.0000");
    }

    @Test
    @Transactional
    void findIdByUserIdAndCurrencyDoesNotLoadEntity() {
        User u = newUser();
        UUID walletId = wallets.save(Wallet.builder().userId(u.getId()).build()).getId();
        em.flush();
        em.clear();

        assertThat(wallets.findIdByUserIdAndCurrency(u.getId(), "VND")).contains(walletId);
        assertThat(em.contains(em.getReference(Wallet.class, walletId))).isTrue(); // proxy only
        assertThat(org.hibernate.Hibernate.isInitialized(em.getReference(Wallet.class, walletId))).isFalse();
    }

    @Test
    void findByIdForUpdateBlocksSecondLocker() throws Exception {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        UUID[] ids = tt.execute(s -> {
            User u = newUser();
            return new UUID[]{u.getId(), wallets.save(Wallet.builder().userId(u.getId()).build()).getId()};
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch locked = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Future<?> holder = pool.submit(() -> tt.executeWithoutResult(s -> {
                wallets.findByIdForUpdate(ids[1]).orElseThrow();
                locked.countDown();
                try { release.await(15, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            assertThatThrownBy(() -> tt.executeWithoutResult(s -> wallets.findByIdForUpdate(ids[1])))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(waitedMs).isGreaterThanOrEqualTo(4_500); // waited for lock_timeout (5s)

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            tt.executeWithoutResult(s -> { wallets.deleteById(ids[1]); users.deleteById(ids[0]); });
        }
    }
}
