package com.mockwallet.ledger;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.service.CashService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The ledger rules enforced by the DATABASE itself (V1 triggers), independent of the Java code:
 * a bug, a bad migration or a manual SQL statement cannot rewrite history or book unbalanced lines.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class LedgerTriggerTest {

    @Autowired RegistrationService registrationService;
    @Autowired CashService cashService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    RegisterResponse user;
    UUID cashInId;

    @BeforeEach
    void setUp() {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        user = registrationService.register(new RegisterRequest(phone, "secret123", null, "Ledger"));
        cashInId = cashService.cashIn(new CashCommand(user.userId(), new BigDecimal("500"), null, "seed",
                UUID.randomUUID().toString())).response().transactionId();
    }

    @Test
    void ledgerLinesCannotBeUpdatedOrDeleted() {
        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entries SET amount = amount + 1 WHERE transaction_id = ?", cashInId))
                .hasStackTraceContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entries WHERE transaction_id = ?", cashInId))
                .hasStackTraceContaining("append-only");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE transaction_id = ?", Integer.class, cashInId))
                .isEqualTo(2);
    }

    @Test
    void anUnbalancedTransactionIsRejectedAtCommit() {
        UUID walletId = jdbc.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, user.userId());
        UUID txId = UUID.randomUUID();

        // One CREDIT line and no DEBIT: each INSERT succeeds, the deferred trigger refuses the COMMIT.
        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO transactions (id, type, status, amount, destination_wallet_id, initiated_by)
                    VALUES (?, 'CASH_IN', 'COMPLETED', 100, ?, ?)""", txId, walletId, user.userId());
            jdbc.update("""
                    INSERT INTO ledger_entries (transaction_id, wallet_id, currency, direction, amount, balance_after)
                    VALUES (?, ?, 'VND', 'CREDIT', 100, 600)""", txId, walletId);
        })).hasStackTraceContaining("Unbalanced ledger");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE id = ?", Integer.class, txId))
                .as("the whole transaction rolled back").isZero();
    }
}
