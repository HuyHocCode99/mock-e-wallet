package com.mockwallet.transaction.service;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.ledger.service.LedgerLine;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResponse;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.exception.InsufficientFundsException;
import com.mockwallet.wallet.repository.WalletRepository;
import com.mockwallet.wallet.service.WalletService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real threads, real commits, against mock_ewallet_test (profile "test").
 * Data is NOT cleaned up: ledger_entries is append-only by design.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class TransferConcurrencyTest {

    private static final int THREADS = 24;

    @Autowired TransferService transferService;
    @Autowired WalletService walletService;
    @Autowired LedgerService ledgerService;
    @Autowired UserRepository users;
    @Autowired WalletRepository wallets;
    @Autowired TransactionRepository transactions;
    @Autowired LedgerEntryRepository ledger;
    @Autowired PlatformTransactionManager txManager;

    /** A->B and B->A at the same time must never deadlock and must conserve money. */
    @Test
    void opposingTransfersDoNotDeadlockAndConserveMoney() throws Exception {
        Party a = newFundedParty("1000");
        Party b = newFundedParty("1000");
        int perDirection = 100;

        List<Callable<TransferResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < perDirection; i++) {
            tasks.add(() -> transferService.transferMoney(cmd(a, b, "1", UUID.randomUUID().toString())).response());
            tasks.add(() -> transferService.transferMoney(cmd(b, a, "1", UUID.randomUUID().toString())).response());
        }
        Outcome o = runConcurrently(tasks);

        assertThat(o.failures).as("failures (deadlock / lock timeout)").isEmpty();
        assertThat(o.successes).hasSize(2 * perDirection);
        assertThat(balance(a)).isEqualByComparingTo("1000");
        assertThat(balance(b)).isEqualByComparingTo("1000");
        assertReconciled(a, b);
    }

    /** 50 concurrent 10-VND transfers from a wallet holding 100: exactly 10 succeed, never negative. */
    @Test
    void concurrentOverdraftAttemptsNeverGoNegative() throws Exception {
        Party a = newFundedParty("100");
        Party b = newFundedParty("0");

        List<Callable<TransferResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(() -> transferService.transferMoney(cmd(a, b, "10", UUID.randomUUID().toString())).response());
        }
        Outcome o = runConcurrently(tasks);

        assertThat(o.successes).hasSize(10);
        assertThat(o.failures).hasSize(40).allMatch(t -> t instanceof InsufficientFundsException);
        assertThat(balance(a)).isEqualByComparingTo("0");
        assertThat(balance(b)).isEqualByComparingTo("100");
        assertReconciled(a, b);
    }

    /** 20 concurrent requests with ONE idempotency key: money moves once, all get the same answer. */
    @Test
    void concurrentRetriesWithSameKeyMoveMoneyOnce() throws Exception {
        Party a = newFundedParty("1000");
        Party b = newFundedParty("0");
        String key = UUID.randomUUID().toString();

        List<Callable<TransferResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> transferService.transferMoney(cmd(a, b, "50", key)).response());
        }
        Outcome o = runConcurrently(tasks);

        assertThat(o.failures).isEmpty();
        assertThat(o.successes).hasSize(20);
        assertThat(o.successes.stream().map(TransferResponse::transactionId).distinct()).hasSize(1);
        assertThat(balance(a)).isEqualByComparingTo("950");
        assertThat(balance(b)).isEqualByComparingTo("50");
        assertReconciled(a, b);
    }

    // ------------------------------------------------------------------ helpers

    record Party(UUID userId, String phone, UUID walletId) { }

    record Outcome(List<TransferResponse> successes, List<Throwable> failures) { }

    private Outcome runConcurrently(List<Callable<TransferResponse>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<TransferResponse>> futures = new ArrayList<>();
            for (Callable<TransferResponse> t : tasks) {
                futures.add(pool.submit(() -> { start.await(); return t.call(); }));
            }
            start.countDown(); // release all threads at once
            List<TransferResponse> ok = new ArrayList<>();
            List<Throwable> failed = new ArrayList<>();
            for (Future<TransferResponse> f : futures) {
                try {
                    ok.add(f.get(60, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    failed.add(e.getCause());
                }
            }
            return new Outcome(ok, failed);
        } finally {
            pool.shutdownNow();
        }
    }

    private TransferCommand cmd(Party from, Party to, String amount, String key) {
        return new TransferCommand(from.userId(), to.phone(), new BigDecimal(amount), null, "concurrency", key);
    }

    private <T> T inTx(Function<org.springframework.transaction.TransactionStatus, T> work) {
        return new TransactionTemplate(txManager).execute(work::apply);
    }

    private Party newFundedParty(String amount) {
        return inTx(s -> {
            User u = users.save(User.builder()
                    .phone("08" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L)))
                    .fullName("Concurrency").passwordHash("x").build());
            UUID walletId = wallets.save(Wallet.builder().userId(u.getId()).build()).getId();
            BigDecimal amt = new BigDecimal(amount);
            if (amt.signum() > 0) {
                UUID cash = wallets.findAll().stream()
                        .filter(w -> "SYSTEM_CASH".equals(w.getSystemCode())).findFirst().orElseThrow().getId();
                walletService.lockInOrder(List.of(cash, walletId));
                BigDecimal cashAfter = walletService.debit(cash, amt);
                BigDecimal walletAfter = walletService.credit(walletId, amt);
                Transaction tx = transactions.saveAndFlush(Transaction.builder()
                        .type(TransactionType.CASH_IN).status(TransactionStatus.COMPLETED)
                        .amount(amt).initiatedBy(u.getId()).destinationWalletId(walletId).build());
                ledgerService.post(tx.getId(), List.of(
                        new LedgerLine(cash, "VND", EntryDirection.DEBIT, amt, cashAfter),
                        new LedgerLine(walletId, "VND", EntryDirection.CREDIT, amt, walletAfter)));
            }
            return new Party(u.getId(), u.getPhone(), walletId);
        });
    }

    private BigDecimal balance(Party p) {
        return wallets.findById(p.walletId()).orElseThrow().getBalance();
    }

    /** Cached wallets.balance must equal SUM(CREDIT) - SUM(DEBIT) from the ledger. */
    private void assertReconciled(Party... parties) {
        for (Party p : parties) {
            assertThat(ledger.computeBalance(p.walletId())).as("ledger vs cache for " + p.phone())
                    .isEqualByComparingTo(balance(p));
        }
    }
}
