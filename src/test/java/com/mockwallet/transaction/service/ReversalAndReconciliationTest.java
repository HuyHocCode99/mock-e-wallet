package com.mockwallet.transaction.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.ledger.dto.ReconciliationIssue.Check;
import com.mockwallet.ledger.dto.ReconciliationReport;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.entity.LedgerEntry;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.ledger.service.ReconciliationService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.ReversalResult;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.repository.WalletRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Reversal + reconciliation on mock_ewallet_test. Most tests COMMIT (real locking, real
 * REPEATABLE READ); the tampering tests are @Transactional and roll back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class ReversalAndReconciliationTest {

    @Autowired ReversalService reversalService;
    @Autowired ReconciliationService reconciliationService;
    @Autowired CashService cashService;
    @Autowired TransferService transferService;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired WalletRepository wallets;
    @Autowired TransactionRepository transactions;
    @Autowired LedgerEntryRepository ledger;
    @Autowired JwtService jwtService;
    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    RegisterResponse alice, bob, admin;

    @BeforeEach
    void setUp() {
        alice = register("Alice");
        bob = register("Bob");
        admin = register("Admin");
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                users.findById(admin.userId()).orElseThrow().setRole(UserRole.ADMIN));
        cashIn(alice, "1000");
    }

    // ------------------------------------------------------------------ reversal

    @Test
    void reversingATransferRestoresBalancesWithMirroredLedgerLines() {
        UUID txId = transfer(alice, bob, "300");

        ReversalResult r = reversalService.reverse(admin.userId(), txId, "Customer dispute #42", key());

        assertThat(balance(alice)).isEqualByComparingTo("1000");
        assertThat(balance(bob)).isEqualByComparingTo("0");

        Transaction original = transactions.findById(txId).orElseThrow();
        assertThat(original.getStatus()).isEqualTo(TransactionStatus.REVERSED);

        Transaction reversal = transactions.findById(r.response().reversalTransactionId()).orElseThrow();
        assertThat(reversal.getType()).isEqualTo(TransactionType.REVERSAL);
        assertThat(reversal.getReversalOfId()).isEqualTo(txId);
        assertThat(reversal.getInitiatedBy()).isEqualTo(admin.userId());   // audit: who
        assertThat(reversal.getDescription()).isEqualTo("Customer dispute #42"); // audit: why
        assertThat(reversal.getAmount()).isEqualByComparingTo("300");

        // Original lines untouched; reversal lines are their exact mirror
        List<LedgerEntry> originalLines = ledger.findByTransactionId(txId);
        List<LedgerEntry> mirror = ledger.findByTransactionId(reversal.getId());
        assertThat(originalLines).hasSize(2);
        assertThat(mirror).hasSize(2);
        for (LedgerEntry o : originalLines) {
            assertThat(mirror).anySatisfy(m -> {
                assertThat(m.getWalletId()).isEqualTo(o.getWalletId());
                assertThat(m.getAmount()).isEqualByComparingTo(o.getAmount());
                assertThat(m.getDirection()).isNotEqualTo(o.getDirection());
            });
        }
        assertThat(reconciliationService.reconcile().issues()).isEmpty();
    }

    @Test
    void secondReversalIsRejectedAndSameKeyReplays() {
        UUID txId = transfer(alice, bob, "100");
        String key = key();
        ReversalResult first = reversalService.reverse(admin.userId(), txId, "refund", key);

        ReversalResult replay = reversalService.reverse(admin.userId(), txId, "refund", key);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.body()).isEqualTo(first.body());

        assertThatThrownBy(() -> reversalService.reverse(admin.userId(), txId, "refund", key()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSACTION_ALREADY_REVERSED);
        assertThat(balance(alice)).isEqualByComparingTo("1000");
    }

    /** 10 admins hit "reverse" on the same transaction at once: exactly one wins. */
    @Test
    void concurrentReversalsOfTheSameTransactionSucceedExactlyOnce() throws Exception {
        UUID txId = transfer(alice, bob, "250");
        int n = 10;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<ReversalResult>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return reversalService.reverse(admin.userId(), txId, "double click", key()); // different keys
                }));
            }
            go.countDown();
            int ok = 0;
            List<Throwable> failures = new ArrayList<>();
            for (Future<ReversalResult> f : futures) {
                try {
                    f.get(60, TimeUnit.SECONDS);
                    ok++;
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            assertThat(ok).isEqualTo(1);
            assertThat(failures).hasSize(n - 1).allSatisfy(t ->
                    assertThat(t).isInstanceOf(BusinessException.class)
                            .extracting("errorCode").isEqualTo(ErrorCode.TRANSACTION_ALREADY_REVERSED));
        } finally {
            pool.shutdownNow();
        }
        assertThat(balance(alice)).isEqualByComparingTo("1000");
        assertThat(balance(bob)).isEqualByComparingTo("0");
        long reversals = transactions.findAll().stream().filter(t -> txId.equals(t.getReversalOfId())).count();
        assertThat(reversals).isEqualTo(1);
    }

    @Test
    void reversalIsRefusedWhenTheReceiverAlreadySpentTheMoney() {
        UUID txId = transfer(alice, bob, "200");
        cashService.cashOut(new CashCommand(bob.userId(), new BigDecimal("150"), null, "spent", key()));

        assertThatThrownBy(() -> reversalService.reverse(admin.userId(), txId, "too late", key()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.REVERSAL_INSUFFICIENT_FUNDS);
        // F6: the message is the API detail, so it names the wallet but never an amount or balance
        assertThatThrownBy(() -> reversalService.reverse(admin.userId(), txId, "too late", key()))
                .hasMessageNotContaining("50.0000").hasMessageNotContaining("200.0000").hasMessageContaining("Wallet ");

        assertThat(transactions.findById(txId).orElseThrow().getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(balance(bob)).isEqualByComparingTo("50");
        assertThat(balance(alice)).isEqualByComparingTo("800");
    }

    @Test
    void reversalsOfReversalsAndNonAdminsAreRefused() {
        UUID txId = transfer(alice, bob, "10");
        UUID reversalId = reversalService.reverse(admin.userId(), txId, "r", key()).response().reversalTransactionId();

        assertThatThrownBy(() -> reversalService.reverse(admin.userId(), reversalId, "again", key()))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSACTION_NOT_REVERSIBLE);
        // Token says ADMIN, database says USER (e.g. demoted 5 minutes ago): refused.
        UUID txId2 = transfer(alice, bob, "10");
        assertThatThrownBy(() -> reversalService.reverse(bob.userId(), txId2, "not admin", key()))
                .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    // ------------------------------------------------------------------ HTTP

    @Test
    void reverseEndpointIsAdminOnly() throws Exception {
        UUID txId = transfer(alice, bob, "40");
        String body = "{\"reason\":\"duplicate charge\"}";

        mvc.perform(post("/api/v1/admin/transactions/" + txId + "/reverse").header("Authorization", bearer(alice, "USER"))
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/transactions/" + txId + "/reverse").header("Authorization", bearer(admin, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MISSING_HEADER"));
        mvc.perform(post("/api/v1/admin/transactions/" + txId + "/reverse").header("Authorization", bearer(admin, "ADMIN"))
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.originalStatus").value("REVERSED"))
                .andExpect(jsonPath("$.data.amount").value("40.0000"));
        mvc.perform(post("/api/v1/admin/transactions/" + UUID.randomUUID() + "/reverse").header("Authorization", bearer(admin, "ADMIN"))
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
    }

    @Test
    void reconciliationEndpointIsAdminOnlyAndUsesRepeatableRead() throws Exception {
        mvc.perform(get("/api/v1/admin/reconciliation").header("Authorization", bearer(alice, "USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/reconciliation").header("Authorization", bearer(admin, "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(true))
                .andExpect(jsonPath("$.data.isolationLevel").value("repeatable read"))
                .andExpect(jsonPath("$.data.issues").isEmpty());
    }

    // ------------------------------------------------------------------ reconciliation

    /** 120 random operations (some fail on purpose), then the whole database must reconcile. */
    @Test
    void reconciliationIsCleanAfterARandomMixOfOperations() {
        List<RegisterResponse> people = List.of(alice, bob, register("Carol"), register("Dan"));
        people.forEach(p -> cashIn(p, "200"));
        Random rnd = new Random(20261102L);
        List<UUID> reversible = new ArrayList<>();
        int succeeded = 0;
        for (int i = 0; i < 120; i++) {
            RegisterResponse p = people.get(rnd.nextInt(people.size()));
            RegisterResponse q = people.get(rnd.nextInt(people.size()));
            BigDecimal amount = BigDecimal.valueOf(1 + rnd.nextInt(9000), 2); // 0.01 .. 90.00
            try {
                switch (rnd.nextInt(4)) {
                    case 0 -> reversible.add(cashService.cashIn(new CashCommand(p.userId(), amount, null, "r", key()))
                            .response().transactionId());
                    case 1 -> reversible.add(cashService.cashOut(new CashCommand(p.userId(), amount, null, "r", key()))
                            .response().transactionId());
                    case 2 -> reversible.add(transfer(p, q, amount.toPlainString()));
                    default -> {
                        if (!reversible.isEmpty()) {
                            UUID t = reversible.remove(rnd.nextInt(reversible.size()));
                            reversalService.reverse(admin.userId(), t, "random", key());
                        }
                    }
                }
                succeeded++;
            } catch (BusinessException expected) {
                // insufficient funds, self transfer, reversal impossible... all fine
            }
        }
        ReconciliationReport report = reconciliationService.reconcile();
        System.out.printf("random mix: %d/120 succeeded; reconciliation ok=%s over %d wallets, %d tx, %d ledger lines (%s)%n",
                succeeded, report.ok(), report.walletsChecked(), report.transactionsChecked(),
                report.ledgerEntriesChecked(), report.isolationLevel());
        assertThat(report.issues()).isEmpty();
        assertThat(report.isolationLevel()).isEqualTo("repeatable read");
        assertThat(report.totalDebit()).isPositive().isEqualByComparingTo(report.totalCredit());
    }

    /** Someone edits a balance directly in SQL: reconciliation must point at that wallet. Rolled back. */
    @Test
    @Transactional
    void tamperedBalanceIsReported() {
        em.createNativeQuery("UPDATE wallets SET balance = balance + 1 WHERE id = :w")
                .setParameter("w", alice.walletId()).executeUpdate();

        ReconciliationReport report = reconciliationService.reconcile();

        assertThat(report.ok()).isFalse();
        assertThat(report.issues()).anySatisfy(i -> {
            assertThat(i.check()).isEqualTo(Check.WALLET_BALANCE_MISMATCH);
            assertThat(i.subjectId()).isEqualTo(alice.walletId());
            assertThat(i.expected()).isEqualTo("1000.0000");
            assertThat(i.actual()).isEqualTo("1001.0000");
        });
        assertThat(report.issues()).anySatisfy(i -> {
            assertThat(i.check()).isEqualTo(Check.LAST_BALANCE_AFTER_MISMATCH);
            assertThat(i.subjectId()).isEqualTo(alice.walletId());
        });
        assertThat(report.issues()).noneMatch(i -> i.check() == Check.SYSTEM_UNBALANCED);
    }

    /**
     * An unbalanced ledger line inserted by hand. The DEFERRED trigger would reject it only at
     * COMMIT; reconciliation sees it inside the transaction. Rolled back, so never committed.
     */
    @Test
    @Transactional
    void unbalancedLedgerIsReported() {
        UUID txId = transfer(alice, bob, "5");
        em.createNativeQuery("""
                INSERT INTO ledger_entries (transaction_id, wallet_id, currency, direction, amount, balance_after, created_at, updated_at)
                VALUES (:tx, :w, 'VND', 'CREDIT', 7, 0, now(), now())""")
                .setParameter("tx", txId).setParameter("w", bob.walletId()).executeUpdate();

        ReconciliationReport report = reconciliationService.reconcile();

        assertThat(report.issues()).anySatisfy(i -> {
            assertThat(i.check()).isEqualTo(Check.TRANSACTION_UNBALANCED);
            assertThat(i.subjectId()).isEqualTo(txId);
        });
        assertThat(report.issues()).anyMatch(i -> i.check() == Check.SYSTEM_UNBALANCED);
    }

    // ------------------------------------------------------------------ helpers

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private void cashIn(RegisterResponse u, String amount) {
        cashService.cashIn(new CashCommand(u.userId(), new BigDecimal(amount), null, "seed", key()));
    }

    private UUID transfer(RegisterResponse from, RegisterResponse to, String amount) {
        return transferService.transferMoney(new TransferCommand(from.userId(), to.phone(), new BigDecimal(amount),
                null, "t", key())).response().transactionId();
    }

    private BigDecimal balance(RegisterResponse u) {
        return wallets.findById(u.walletId()).orElseThrow().getBalance();
    }

    private String bearer(RegisterResponse u, String role) {
        return "Bearer " + jwtService.issue(u.userId(), role).token();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
