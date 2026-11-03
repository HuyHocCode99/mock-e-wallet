package com.mockwallet.transaction.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.entity.LedgerEntry;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.ledger.service.ReconciliationService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResult;
import com.mockwallet.transaction.entity.FeeRule;
import com.mockwallet.transaction.entity.FeeType;
import com.mockwallet.transaction.entity.LimitRule;
import com.mockwallet.transaction.entity.LimitType;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.exception.LimitExceededException;
import com.mockwallet.transaction.repository.FeeRuleRepository;
import com.mockwallet.transaction.repository.LimitRuleRepository;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.exception.InsufficientFundsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fees and limits on the real test database, with the V3 default rules:
 * TRANSFER 0.1% from 10M (min 10,000, max 30,000); CASH_OUT 1,000 + 0.05% from 1M (min 2,000, max 15,000).
 * Tight limits are set as per-user overrides so other tests keep the generous defaults.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class FeeAndLimitTest {

    @Autowired TransferService transferService;
    @Autowired CashService cashService;
    @Autowired ReversalService reversalService;
    @Autowired ReconciliationService reconciliationService;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired TransactionRepository transactions;
    @Autowired LedgerEntryRepository ledger;
    @Autowired FeeRuleRepository feeRules;
    @Autowired LimitRuleRepository limitRules;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager txManager;

    RegisterResponse alice;
    RegisterResponse bob;
    UUID feeWallet;

    @BeforeEach
    void setUp() {
        alice = register("Alice");
        bob = register("Bob");
        feeWallet = jdbc.queryForObject("SELECT id FROM wallets WHERE system_code = 'SYSTEM_FEE'", UUID.class);
    }

    // ------------------------------------------------------------------ 3-line ledger

    @Test
    void paidTransferWritesThreeBalancedLines() {
        cashIn(alice, "40000000");
        BigDecimal feeBefore = balanceOf(feeWallet);

        TransferResult r = transfer(alice, bob, "25000000");   // 0.1% = 25,000 (between min and max)

        assertThat(r.response().feeAmount()).isEqualByComparingTo("25000");
        Transaction tx = transactions.findById(r.response().transactionId()).orElseThrow();
        assertThat(tx.getFeeAmount()).isEqualByComparingTo("25000");

        List<LedgerEntry> lines = ledger.findByTransactionId(tx.getId());
        assertThat(lines).hasSize(3);
        assertThat(line(lines, walletOf(alice), EntryDirection.DEBIT)).isEqualByComparingTo("25025000");
        assertThat(line(lines, walletOf(bob), EntryDirection.CREDIT)).isEqualByComparingTo("25000000");
        assertThat(line(lines, feeWallet, EntryDirection.CREDIT)).isEqualByComparingTo("25000");
        assertThat(sum(lines, EntryDirection.DEBIT)).isEqualByComparingTo(sum(lines, EntryDirection.CREDIT));

        assertThat(balance(alice)).isEqualByComparingTo("14975000");   // 40M - 25M - 25,000
        assertThat(balance(bob)).isEqualByComparingTo("25000000");
        assertThat(balanceOf(feeWallet).subtract(feeBefore)).isEqualByComparingTo("25000");
        assertThat(reconciliationService.reconcile().issues()).isEmpty();
    }

    @Test
    void freeTransferKeepsTwoLines() {
        cashIn(alice, "1000");
        UUID txId = transfer(alice, bob, "300").response().transactionId();

        assertThat(ledger.findByTransactionId(txId)).hasSize(2);
        assertThat(transactions.findById(txId).orElseThrow().getFeeAmount()).isZero();
    }

    @Test
    void balanceMustCoverAmountPlusFee() {
        cashIn(alice, "10000000");   // exactly the amount, not the 10,000 fee
        BigDecimal feeBefore = balanceOf(feeWallet);

        assertThatThrownBy(() -> transfer(alice, bob, "10000000")).isInstanceOf(InsufficientFundsException.class);

        assertThat(balance(alice)).isEqualByComparingTo("10000000");
        assertThat(balanceOf(feeWallet)).isEqualByComparingTo(feeBefore);
    }

    @Test
    void cashOutAboveOneMillionPaysTheSeededFee() {
        cashIn(alice, "6000000");
        UUID txId = cashService.cashOut(new CashCommand(alice.userId(), new BigDecimal("5000000"), null, null, key()))
                .response().transactionId();

        List<LedgerEntry> lines = ledger.findByTransactionId(txId);
        assertThat(lines).hasSize(3);
        assertThat(line(lines, walletOf(alice), EntryDirection.DEBIT)).isEqualByComparingTo("5003500");   // 1,000 + 0.05%
        assertThat(line(lines, feeWallet, EntryDirection.CREDIT)).isEqualByComparingTo("3500");
        assertThat(balance(alice)).isEqualByComparingTo("996500");
    }

    @Test
    void cashInPaysAFeeOnlyWhenARuleMatches() {
        // A rule for a band no other test uses; switched off again afterwards.
        FeeRule rule = feeRules.saveAndFlush(FeeRule.builder().transactionType("CASH_IN").currency("VND")
                .feeType(FeeType.FLAT).flatAmount(new BigDecimal("5000")).percentRate(BigDecimal.ZERO)
                .minAmount(new BigDecimal("123456000")).maxAmount(new BigDecimal("123457000"))
                .minFee(BigDecimal.ZERO).active(true).effectiveFrom(Instant.now().minusSeconds(60)).build());
        try {
            UUID txId = cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("123456789"), null, null, key()))
                    .response().transactionId();

            List<LedgerEntry> lines = ledger.findByTransactionId(txId);
            assertThat(lines).hasSize(3);
            assertThat(line(lines, feeWallet, EntryDirection.CREDIT)).isEqualByComparingTo("5000");
            assertThat(sum(lines, EntryDirection.DEBIT)).isEqualByComparingTo("123461789");   // SYSTEM_CASH: amount + fee
            assertThat(balance(alice)).isEqualByComparingTo("123456789");                     // the user receives the amount
        } finally {
            rule.setActive(false);
            feeRules.saveAndFlush(rule);
        }
    }

    @Test
    void reversalRefundsTheFeeWithThreeMirroredLines() {
        cashIn(alice, "40000000");
        RegisterResponse admin = admin();
        BigDecimal feeBefore = balanceOf(feeWallet);
        UUID original = transfer(alice, bob, "20000000").response().transactionId();   // fee 20,000

        UUID reversalId = reversalService.reverse(admin.userId(), original, "dispute", key()).response().reversalTransactionId();

        List<LedgerEntry> mirror = ledger.findByTransactionId(reversalId);
        assertThat(mirror).hasSize(3);
        assertThat(line(mirror, walletOf(alice), EntryDirection.CREDIT)).isEqualByComparingTo("20020000");
        assertThat(line(mirror, walletOf(bob), EntryDirection.DEBIT)).isEqualByComparingTo("20000000");
        assertThat(line(mirror, feeWallet, EntryDirection.DEBIT)).isEqualByComparingTo("20000");
        assertThat(transactions.findById(reversalId).orElseThrow().getFeeAmount()).isEqualByComparingTo("20000");

        assertThat(balance(alice)).isEqualByComparingTo("40000000");
        assertThat(balance(bob)).isZero();
        assertThat(balanceOf(feeWallet)).isEqualByComparingTo(feeBefore);
        assertThat(reconciliationService.reconcile().issues()).isEmpty();
    }

    // ------------------------------------------------------------------ limits

    @Test
    void perTransactionDefaultLimit() {
        cashIn(alice, "60000000");
        assertThatThrownBy(() -> transfer(alice, bob, "50000001"))
                .isInstanceOf(LimitExceededException.class)
                .hasMessageContaining("per-transaction");
        assertThat(balance(alice)).isEqualByComparingTo("60000000");
    }

    @Test
    void thirtyParallelTransfersStopExactlyAtTheDailyCountLimit() throws Exception {
        cashIn(alice, "100000");
        userLimit(alice, "TRANSFER", LimitType.DAILY, "100000000", 10);

        List<String> outcomes = runInParallel(30, () -> transfer(alice, bob, "100"));

        assertThat(outcomes).filteredOn("OK"::equals).hasSize(10);
        assertThat(outcomes).filteredOn("LIMIT_EXCEEDED"::equals).hasSize(20);
        assertThat(completedTransfers(alice)).isEqualTo(10);
        assertThat(balance(alice)).isEqualByComparingTo("99000");   // 100,000 - 10 x 100
        assertThat(reconciliationService.reconcile().issues()).isEmpty();
    }

    @Test
    void thirtyParallelTransfersStopExactlyAtTheDailyAmountLimit() throws Exception {
        cashIn(alice, "100000");
        userLimit(alice, "TRANSFER", LimitType.DAILY, "1000", null);   // 10 x 100

        List<String> outcomes = runInParallel(30, () -> transfer(alice, bob, "100"));

        assertThat(outcomes).filteredOn("OK"::equals).hasSize(10);
        assertThat(outcomes).filteredOn("LIMIT_EXCEEDED"::equals).hasSize(20);
        assertThat(balance(bob)).isEqualByComparingTo("1000");
    }

    @Test
    void userOverrideWinsAndAReversalGivesTheRoomBack() {
        cashIn(alice, "10000");
        userLimit(alice, "TRANSFER", LimitType.DAILY, "100000000", 2);
        UUID first = transfer(alice, bob, "100").response().transactionId();
        transfer(alice, bob, "100");
        assertThatThrownBy(() -> transfer(alice, bob, "100")).isInstanceOf(LimitExceededException.class);

        reversalService.reverse(admin().userId(), first, "mistake", key());   // first is REVERSED: no longer counted

        transfer(alice, bob, "100");
        assertThat(completedTransfers(alice)).isEqualTo(2);
    }

    @Test
    void allTypesRuleCountsCashInsAndTransfersTogether() {
        userLimit(alice, "ALL", LimitType.MONTHLY, "1000", null);
        cashIn(alice, "600");
        transfer(alice, bob, "300");
        assertThatThrownBy(() -> transfer(alice, bob, "200")).isInstanceOf(LimitExceededException.class)
                .hasMessageContaining("monthly overall");
        assertThatThrownBy(() -> cashIn(alice, "101")).isInstanceOf(LimitExceededException.class);
    }

    // ------------------------------------------------------------------ endpoints

    @Test
    void feeQuoteIsReadOnlyAndMatchesTheTransfer() throws Exception {
        String bearer = "Bearer " + jwtService.issue(alice.userId(), "USER").token();
        mvc.perform(get("/api/v1/fees/quote").param("type", "TRANSFER").param("amount", "25000000").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fee").value("25000.0000"))
                .andExpect(jsonPath("$.data.total").value("25025000.0000"));
        mvc.perform(get("/api/v1/fees/quote").param("amount", "300").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fee").value("0.0000"));
        mvc.perform(get("/api/v1/fees/quote").param("type", "REVERSAL").param("amount", "1").header("Authorization", bearer))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/fees/quote").param("amount", "1")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminViewsAndEditsRules() throws Exception {
        String adminBearer = "Bearer " + jwtService.issue(admin().userId(), "ADMIN").token();

        mvc.perform(get("/api/v1/admin/fee-rules").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.transactionType == 'TRANSFER' && @.feeType == 'PERCENT')]").exists());

        // Per-user override, then the same active slot again -> 409
        String body = """
                {"userId":"%s","transactionType":"TRANSFER","limitType":"DAILY","maxAmount":"5000000","maxCount":20}
                """.formatted(bob.userId());
        mvc.perform(post("/api/v1/admin/limit-rules").header("Authorization", adminBearer)
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.maxAmount").value("5000000.0000"));
        mvc.perform(post("/api/v1/admin/limit-rules").header("Authorization", adminBearer)
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/admin/limit-rules").param("userId", bob.userId().toString()).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].maxCount").value(20));

        // Invalid fee rule (maxFee < minFee) -> 400, nothing stored
        UUID anyRule = feeRules.findAll().get(0).getId();
        mvc.perform(put("/api/v1/admin/fee-rules/{id}", anyRule).header("Authorization", adminBearer)
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionType\":\"TRANSFER\",\"feeType\":\"FLAT\",\"flatAmount\":\"1\",\"minFee\":\"10\",\"maxFee\":\"5\"}"))
                .andExpect(status().isBadRequest());

        String userBearer = "Bearer " + jwtService.issue(alice.userId(), "USER").token();
        mvc.perform(get("/api/v1/admin/fee-rules").header("Authorization", userBearer)).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ helpers

    private List<String> runInParallel(int n, Runnable call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        call.run();
                        return "OK";
                    } catch (BusinessException e) {
                        return e.getErrorCode().name();
                    }
                }));
            }
            start.countDown();   // release all threads at once
            List<String> outcomes = new ArrayList<>();
            for (Future<String> f : futures) {
                outcomes.add(f.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private void userLimit(RegisterResponse u, String type, LimitType limitType, String maxAmount, Integer maxCount) {
        limitRules.saveAndFlush(LimitRule.builder().userId(u.userId()).transactionType(type).limitType(limitType)
                .currency("VND").maxAmount(new BigDecimal(maxAmount)).maxCount(maxCount).active(true).build());
    }

    private long completedTransfers(RegisterResponse u) {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE initiated_by = ? AND type = 'TRANSFER' AND status = 'COMPLETED'",
                Long.class, u.userId());
    }

    private static BigDecimal line(List<LedgerEntry> lines, UUID walletId, EntryDirection direction) {
        return lines.stream().filter(l -> l.getWalletId().equals(walletId) && l.getDirection() == direction)
                .map(LedgerEntry::getAmount).findFirst().orElseThrow();
    }

    private static BigDecimal sum(List<LedgerEntry> lines, EntryDirection direction) {
        return lines.stream().filter(l -> l.getDirection() == direction).map(LedgerEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private TransferResult transfer(RegisterResponse from, RegisterResponse to, String amount) {
        return transferService.transferMoney(new TransferCommand(from.userId(), to.phone(), new BigDecimal(amount), null, "t", key()));
    }

    private void cashIn(RegisterResponse u, String amount) {
        cashService.cashIn(new CashCommand(u.userId(), new BigDecimal(amount), null, "seed", key()));
    }

    private UUID walletOf(RegisterResponse u) {
        return jdbc.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, u.userId());
    }

    private BigDecimal balance(RegisterResponse u) {
        return balanceOf(walletOf(u));
    }

    private BigDecimal balanceOf(UUID walletId) {
        return jdbc.queryForObject("SELECT balance FROM wallets WHERE id = ?", BigDecimal.class, walletId);
    }

    private RegisterResponse admin() {
        RegisterResponse a = register("Admin");
        new TransactionTemplate(txManager).executeWithoutResult(s -> users.findById(a.userId()).orElseThrow().setRole(UserRole.ADMIN));
        return a;
    }

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
