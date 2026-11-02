package com.mockwallet.transaction.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.repository.WalletRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real threads and commits on mock_ewallet_test. Calls the services directly (no PIN, no HTTP)
 * to measure the money path itself, including the SYSTEM_CASH hot row.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class CashConcurrencyTest {

    @Autowired CashService cashService;
    @Autowired TransferService transferService;
    @Autowired RegistrationService registrationService;
    @Autowired WalletRepository wallets;
    @Autowired LedgerEntryRepository ledger;
    @Autowired TransactionRepository transactions;

    @Test
    void fiftyConcurrentCashInsOnOneWalletAllSucceedAndReconcile() throws Exception {
        RegisterResponse u = register();
        UUID cash = wallets.findIdBySystemCode("SYSTEM_CASH").orElseThrow();
        BigDecimal cashBefore = balance(cash);
        long txBefore = transactions.count();

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(() -> cashService.cashIn(cmd(u, "10")));
        }
        long start = System.nanoTime();
        List<Throwable> failures = run(tasks);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        System.out.printf("50 concurrent cash-ins (all locking SYSTEM_CASH): %d ms total, ~%.1f ms each%n", ms, ms / 50.0);

        assertThat(failures).isEmpty();
        assertThat(balance(u.walletId())).isEqualByComparingTo("500");
        assertThat(balance(cash)).isEqualByComparingTo(cashBefore.subtract(new BigDecimal("500")));
        assertThat(transactions.count()).isEqualTo(txBefore + 50);
        assertReconciled(u.walletId(), cash);
    }

    /**
     * Cash-in, cash-out and transfers in BOTH directions at once. Every flow locks through
     * WalletService.lockInOrder, so SYSTEM_CASH is ordered like any other wallet: no deadlock.
     */
    @Test
    void mixedCashAndTransfersDoNotDeadlockAndConserveMoney() throws Exception {
        RegisterResponse a = register();
        RegisterResponse b = register();
        UUID cash = wallets.findIdBySystemCode("SYSTEM_CASH").orElseThrow();
        cashService.cashIn(cmd(a, "1000"));
        cashService.cashIn(cmd(b, "1000"));
        BigDecimal cashBefore = balance(cash);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            tasks.add(() -> cashService.cashIn(cmd(a, "2")));
            tasks.add(() -> cashService.cashOut(cmd(b, "1")));
            tasks.add(() -> transferService.transferMoney(transfer(a, b, "3")));
            tasks.add(() -> transferService.transferMoney(transfer(b, a, "3")));
        }
        List<Throwable> failures = run(tasks);

        assertThat(failures).as("deadlocks / lock timeouts").isEmpty();
        // a: +25*2 (cash-in), transfers cancel out; b: -25*1 (cash-out)
        assertThat(balance(a.walletId())).isEqualByComparingTo("1050");
        assertThat(balance(b.walletId())).isEqualByComparingTo("975");
        assertThat(balance(cash)).isEqualByComparingTo(cashBefore.subtract(new BigDecimal("50")).add(new BigDecimal("25")));
        assertReconciled(a.walletId(), b.walletId(), cash);
    }

    // ------------------------------------------------------------------ helpers

    private List<Throwable> run(List<Callable<Object>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(24);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> t : tasks) {
                futures.add(pool.submit(() -> { go.await(); return t.call(); }));
            }
            go.countDown();
            List<Throwable> failures = new ArrayList<>();
            for (Future<Object> f : futures) {
                try {
                    f.get(60, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            return failures;
        } finally {
            pool.shutdownNow();
        }
    }

    private RegisterResponse register() {
        String phone = "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, "Cash Concurrency"));
    }

    private static CashCommand cmd(RegisterResponse u, String amount) {
        return new CashCommand(u.userId(), new BigDecimal(amount), null, "concurrency", UUID.randomUUID().toString());
    }

    private static TransferCommand transfer(RegisterResponse from, RegisterResponse to, String amount) {
        return new TransferCommand(from.userId(), to.phone(), new BigDecimal(amount), null, "mix",
                UUID.randomUUID().toString());
    }

    private BigDecimal balance(UUID walletId) {
        return wallets.findById(walletId).orElseThrow().getBalance();
    }

    private void assertReconciled(UUID... walletIds) {
        for (UUID id : walletIds) {
            assertThat(ledger.computeBalance(id)).as("ledger SUM vs cached balance for " + id)
                    .isEqualByComparingTo(balance(id));
        }
    }
}
