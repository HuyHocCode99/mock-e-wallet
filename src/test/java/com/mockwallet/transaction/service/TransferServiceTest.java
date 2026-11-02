package com.mockwallet.transaction.service;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.IdempotencyConflictException;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.entity.LedgerEntry;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.ledger.service.LedgerLine;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResponse;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.exception.InvalidTransferException;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.exception.InsufficientFundsException;
import com.mockwallet.wallet.repository.WalletRepository;
import com.mockwallet.wallet.service.WalletService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

/**
 * Real PostgreSQL, every test rolled back. The deferred balance trigger is forced to run
 * with SET CONSTRAINTS ALL IMMEDIATE. Concurrency (many threads) is NOT covered here.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class TransferServiceTest {

    @Autowired TransferService transferService;
    @Autowired WalletService walletService;
    @Autowired LedgerService ledgerService;
    @Autowired UserRepository users;
    @Autowired WalletRepository wallets;
    @Autowired TransactionRepository transactions;
    @Autowired LedgerEntryRepository ledger;
    @Autowired EntityManager em;

    User alice, bob;
    UUID aliceWallet, bobWallet, cashWallet;

    @BeforeEach
    void setUp() {
        alice = newUser();
        bob = newUser();
        aliceWallet = wallets.save(Wallet.builder().userId(alice.getId()).build()).getId();
        bobWallet = wallets.save(Wallet.builder().userId(bob.getId()).build()).getId();
        cashWallet = wallets.findAll().stream()
                .filter(w -> "SYSTEM_CASH".equals(w.getSystemCode())).findFirst().orElseThrow().getId();
        cashIn(alice.getId(), aliceWallet, new BigDecimal("1000"));
        em.flush();
        em.clear(); // start each test with nothing loaded, like a fresh request
    }

    @Test
    void transferMovesMoneyAndWritesBalancedLedger() {
        TransferResponse r = transferService.transferMoney(cmd("300.5", "k1")).response();

        assertThat(r.status()).isEqualTo("COMPLETED");
        assertThat(r.senderBalanceAfter()).isEqualByComparingTo("699.5");
        assertDeferredLedgerCheckPasses();

        assertThat(wallets.findById(aliceWallet).orElseThrow().getBalance()).isEqualByComparingTo("699.5");
        assertThat(wallets.findById(bobWallet).orElseThrow().getBalance()).isEqualByComparingTo("300.5");
        // cached balance == ledger
        assertThat(ledger.computeBalance(aliceWallet)).isEqualByComparingTo("699.5");
        assertThat(ledger.computeBalance(bobWallet)).isEqualByComparingTo("300.5");

        List<LedgerEntry> lines = ledger.findByTransactionId(r.transactionId());
        assertThat(lines).hasSize(2);
        assertThat(lines).anySatisfy(l -> {
            assertThat(l.getWalletId()).isEqualTo(aliceWallet);
            assertThat(l.getDirection()).isEqualTo(EntryDirection.DEBIT);
            assertThat(l.getBalanceAfter()).isEqualByComparingTo("699.5");
        });
        assertThat(lines).anySatisfy(l -> {
            assertThat(l.getWalletId()).isEqualTo(bobWallet);
            assertThat(l.getDirection()).isEqualTo(EntryDirection.CREDIT);
            assertThat(l.getBalanceAfter()).isEqualByComparingTo("300.5");
        });

        Transaction tx = transactions.findById(r.transactionId()).orElseThrow();
        assertThat(tx.getType()).isEqualTo(TransactionType.TRANSFER);
        assertThat(tx.getInitiatedBy()).isEqualTo(alice.getId());
        assertThat(tx.getFeeAmount()).isEqualByComparingTo("0");
        assertThat(tx.getCompletedAt()).isNotNull();
    }

    @Test
    void retryWithSameKeyReplaysResponseWithoutMovingMoneyAgain() {
        TransferResponse first = transferService.transferMoney(cmd("100", "k-retry")).response();
        long txCountAfterFirst = transactions.count();
        TransferResponse second = transferService.transferMoney(cmd("100.0000", "k-retry")).response();

        assertThat(second.transactionId()).isEqualTo(first.transactionId());
        assertThat(second.senderBalanceAfter()).isEqualByComparingTo(first.senderBalanceAfter());
        assertThat(wallets.findById(aliceWallet).orElseThrow().getBalance()).isEqualByComparingTo("900");
        assertThat(transactions.count()).isEqualTo(txCountAfterFirst); // replay created nothing
        assertThat(ledger.computeBalance(bobWallet)).isEqualByComparingTo("100");
    }

    @Test
    void sameKeyWithDifferentPayloadIsRejected() {
        transferService.transferMoney(cmd("100", "k-dup")).response();
        assertThatThrownBy(() -> transferService.transferMoney(cmd("200", "k-dup")).response())
                .isInstanceOf(IdempotencyConflictException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void insufficientFundsIsRejected() {
        assertThatThrownBy(() -> transferService.transferMoney(cmd("1000.0001", "k-poor")).response())
                .isInstanceOf(InsufficientFundsException.class);
    }

    @Test
    void selfTransferIsRejected() {
        TransferCommand self = new TransferCommand(alice.getId(), alice.getPhone(),
                new BigDecimal("1"), null, null, "k-self");
        assertThatThrownBy(() -> transferService.transferMoney(self).response())
                .isInstanceOf(InvalidTransferException.class).hasMessageContaining("yourself");
    }

    @Test
    void invalidInputIsRejectedBeforeTouchingTheDatabase() {
        assertThatThrownBy(() -> transferService.transferMoney(cmd("0", "k")).response())
                .isInstanceOf(InvalidTransferException.class);
        assertThatThrownBy(() -> transferService.transferMoney(cmd("1.00001", "k")).response())
                .isInstanceOf(InvalidTransferException.class);
        assertThatThrownBy(() -> transferService.transferMoney(cmd("1", " ")).response())
                .isInstanceOf(InvalidTransferException.class);
        assertThatThrownBy(() -> transferService.transferMoney(cmd("1", "x".repeat(129))).response())
                .isInstanceOf(InvalidTransferException.class);
        assertThatThrownBy(() -> transferService.transferMoney(cmd("1000000000000000", "k")).response())
                .isInstanceOf(InvalidTransferException.class).hasMessageContaining("too large");
    }

    @Test
    void walletServiceRefusesToChangeAnUnlockedWallet() {
        wallets.findById(aliceWallet).orElseThrow(); // plain, unlocked load
        assertThatThrownBy(() -> walletService.debit(aliceWallet, BigDecimal.ONE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("locked");
    }

    // ------------------------------------------------------------------ helpers

    private TransferCommand cmd(String amount, String key) {
        return new TransferCommand(alice.getId(), bob.getPhone(), new BigDecimal(amount), null, "test", key);
    }

    private User newUser() {
        return users.save(User.builder()
                .phone("09" + String.format("%08d", (long) (Math.random() * 100_000_000)))
                .fullName("Test").passwordHash("x").build());
    }

    /** Funds a wallet the proper way: CASH_IN from SYSTEM_CASH with ledger lines. */
    private void cashIn(UUID userId, UUID walletId, BigDecimal amount) {
        walletService.lockInOrder(List.of(cashWallet, walletId));
        BigDecimal cashAfter = walletService.debit(cashWallet, amount);
        BigDecimal walletAfter = walletService.credit(walletId, amount);
        Transaction tx = transactions.saveAndFlush(Transaction.builder()
                .type(TransactionType.CASH_IN).status(com.mockwallet.transaction.entity.TransactionStatus.COMPLETED)
                .amount(amount).initiatedBy(userId).destinationWalletId(walletId).build());
        ledgerService.post(tx.getId(), List.of(
                new LedgerLine(cashWallet, "VND", EntryDirection.DEBIT, amount, cashAfter),
                new LedgerLine(walletId, "VND", EntryDirection.CREDIT, amount, walletAfter)));
    }

    /** Runs the DEFERRED trg_ledger_balanced now instead of at COMMIT (test rolls back). */
    private void assertDeferredLedgerCheckPasses() {
        em.flush();
        assertThatCode(() -> em.createNativeQuery("SET CONSTRAINTS ALL IMMEDIATE").executeUpdate())
                .doesNotThrowAnyException();
    }
}
