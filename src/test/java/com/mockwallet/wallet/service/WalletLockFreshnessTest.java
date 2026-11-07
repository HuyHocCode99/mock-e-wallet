package com.mockwallet.wallet.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.entity.WalletStatus;
import com.mockwallet.wallet.repository.WalletRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 20, F5: lockInOrder must hand back the NEWEST row, even when the Wallet was already loaded
 * (unlocked) earlier in the same transaction. Hibernate keeps its in-memory copy for managed
 * entities, so locking alone would return the stale status/balance.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class WalletLockFreshnessTest {

    @Autowired RegistrationService registrationService;
    @Autowired WalletService walletService;
    @Autowired WalletRepository walletRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    /** Changed through JPA (version bumped): before the fix the lock query failed the @Version check -> 500. */
    @Test
    void lockInOrderReloadsAWalletChangedWithAVersionBump() {
        assertLockSeesTheNewRow("UPDATE wallets SET status = 'FROZEN', version = version + 1 WHERE id = ?");
    }

    /** Changed without a version bump (raw SQL): before the fix the stale copy was returned silently. */
    @Test
    void lockInOrderReloadsAWalletChangedWithoutAVersionBump() {
        assertLockSeesTheNewRow("UPDATE wallets SET status = 'FROZEN' WHERE id = ?");
    }

    private void assertLockSeesTheNewRow(String change) {
        String phone = "05" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        UUID walletId = registrationService.register(new RegisterRequest(phone, "secret123", null, "Fresh")).walletId();

        new TransactionTemplate(txManager).executeWithoutResult(outer -> {
            Wallet loadedEarly = walletRepository.findById(walletId).orElseThrow();   // ACTIVE, no lock
            assertThat(loadedEarly.getStatus()).isEqualTo(WalletStatus.ACTIVE);

            // Another transaction changes the row and commits (as an admin freeze would).
            TransactionTemplate other = new TransactionTemplate(txManager);
            other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            other.executeWithoutResult(s -> jdbc.update(change, walletId));

            WalletSnapshot locked = walletService.lockInOrder(List.of(walletId)).get(walletId);
            assertThat(locked.status()).isEqualTo(WalletStatus.FROZEN);       // before the fix: ACTIVE (stale)
            assertThat(loadedEarly.getStatus()).isEqualTo(WalletStatus.FROZEN);  // the managed copy was refreshed
        });
    }
}
