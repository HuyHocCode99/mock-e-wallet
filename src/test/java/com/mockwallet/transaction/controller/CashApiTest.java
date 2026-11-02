package com.mockwallet.transaction.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.entity.LedgerEntry;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.repository.WalletRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** POST /api/v1/wallet/cash-in and /cash-out end to end. Commits to mock_ewallet_test. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class CashApiTest {

    static final String PIN = "482915";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RegistrationService registrationService;
    @Autowired PinService pinService;
    @Autowired JwtService jwtService;
    @Autowired WalletRepository wallets;
    @Autowired TransactionRepository transactions;
    @Autowired LedgerEntryRepository ledger;
    @Autowired StringRedisTemplate redis;

    RegisterResponse user;
    String bearer;
    UUID cashWalletId;

    @BeforeEach
    void setUp() {
        Objects.requireNonNull(redis.getConnectionFactory()).getConnection().serverCommands().flushDb();
        String phone = "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        user = registrationService.register(new RegisterRequest(phone, "secret123", null, "Cash Test"));
        pinService.setPin(user.userId(), null, PIN);
        bearer = "Bearer " + jwtService.issue(user.userId(), "USER").token();
        cashWalletId = wallets.findIdBySystemCode("SYSTEM_CASH").orElseThrow();
    }

    private ResultActions cashIn(String key, String amount) throws Exception {
        return mvc.perform(post("/api/v1/wallet/cash-in").header("Authorization", bearer)
                .header("X-Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":%s,\"description\":\"top up\"}".formatted(amount)));
    }

    private ResultActions cashOut(String key, String amount, String pin) throws Exception {
        return mvc.perform(post("/api/v1/wallet/cash-out").header("Authorization", bearer)
                .header("X-Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":%s,\"pin\":\"%s\"}".formatted(amount, pin)));
    }

    private BigDecimal balance(UUID walletId) {
        return wallets.findById(walletId).orElseThrow().getBalance();
    }

    private void assertReconciled(UUID walletId) {
        assertThat(ledger.computeBalance(walletId)).as("ledger SUM vs cached balance").isEqualByComparingTo(balance(walletId));
    }

    @Test
    void cashInDebitsSystemCashAndCreditsUser() throws Exception {
        BigDecimal cashBefore = balance(cashWalletId);
        String body = cashIn(UUID.randomUUID().toString(), "250.75")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.type").value("CASH_IN"))
                .andExpect(jsonPath("$.data.amount").value("250.7500"))
                .andExpect(jsonPath("$.data.balanceAfter").value("250.7500"))
                .andReturn().getResponse().getContentAsString();
        UUID txId = UUID.fromString(json.readTree(body).at("/data/transactionId").asText());

        Transaction tx = transactions.findById(txId).orElseThrow();
        assertThat(tx.getType()).isEqualTo(TransactionType.CASH_IN);
        assertThat(tx.getSourceWalletId()).isEqualTo(cashWalletId);       // debited
        assertThat(tx.getDestinationWalletId()).isEqualTo(user.walletId()); // credited

        List<LedgerEntry> lines = ledger.findByTransactionId(txId);
        assertThat(lines).hasSize(2);
        assertThat(lines).anySatisfy(l -> {
            assertThat(l.getWalletId()).isEqualTo(cashWalletId);
            assertThat(l.getDirection()).isEqualTo(EntryDirection.DEBIT);
        });
        assertThat(lines).anySatisfy(l -> {
            assertThat(l.getWalletId()).isEqualTo(user.walletId());
            assertThat(l.getDirection()).isEqualTo(EntryDirection.CREDIT);
            assertThat(l.getBalanceAfter()).isEqualByComparingTo("250.75");
        });

        assertThat(balance(cashWalletId)).isEqualByComparingTo(cashBefore.subtract(new BigDecimal("250.75")));
        assertReconciled(user.walletId());
        assertReconciled(cashWalletId);
    }

    @Test
    void cashOutWithPinDebitsUserAndCreditsSystemCash() throws Exception {
        cashIn(UUID.randomUUID().toString(), "500").andExpect(status().isCreated());
        BigDecimal cashBefore = balance(cashWalletId);

        String body = cashOut(UUID.randomUUID().toString(), "120", PIN)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.type").value("CASH_OUT"))
                .andExpect(jsonPath("$.data.balanceAfter").value("380.0000"))
                .andReturn().getResponse().getContentAsString();
        UUID txId = UUID.fromString(json.readTree(body).at("/data/transactionId").asText());

        Transaction tx = transactions.findById(txId).orElseThrow();
        assertThat(tx.getSourceWalletId()).isEqualTo(user.walletId());
        assertThat(tx.getDestinationWalletId()).isEqualTo(cashWalletId);
        assertThat(ledger.findByTransactionId(txId)).anySatisfy(l -> {
            assertThat(l.getWalletId()).isEqualTo(user.walletId());
            assertThat(l.getDirection()).isEqualTo(EntryDirection.DEBIT);
        });
        assertThat(balance(cashWalletId)).isEqualByComparingTo(cashBefore.add(new BigDecimal("120")));
        assertReconciled(user.walletId());
        assertReconciled(cashWalletId);
    }

    @Test
    void cashOutAboveBalanceIs422AndNothingMoves() throws Exception {
        cashIn(UUID.randomUUID().toString(), "100").andExpect(status().isCreated());
        long txCount = transactions.count();

        cashOut(UUID.randomUUID().toString(), "100.0001", PIN)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        assertThat(balance(user.walletId())).isEqualByComparingTo("100");
        assertThat(transactions.count()).isEqualTo(txCount);
    }

    @Test
    void cashOutNeedsTheCorrectPin() throws Exception {
        cashIn(UUID.randomUUID().toString(), "100");
        cashOut(UUID.randomUUID().toString(), "10", "730264")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_PIN"));
        mvc.perform(post("/api/v1/wallet/cash-out").header("Authorization", bearer)
                        .header("X-Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.pin").exists());
        assertThat(balance(user.walletId())).isEqualByComparingTo("100");
    }

    @Test
    void cashInRetryReplaysAndTheKeyCannotBeReusedForCashOut() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = cashIn(key, "50").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = cashIn(key, "50")
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotency-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second)).isEqualTo(json.readTree(first));
        assertThat(balance(user.walletId())).isEqualByComparingTo("50");

        cashOut(key, "50", PIN)    // same key, different operation -> different request hash
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(balance(user.walletId())).isEqualByComparingTo("50");
    }

    @Test
    void missingIdempotencyKeyOrTokenIsRejected() throws Exception {
        mvc.perform(post("/api/v1/wallet/cash-in").header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_HEADER"));
        mvc.perform(post("/api/v1/wallet/cash-in").header("X-Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":10}"))
                .andExpect(status().isUnauthorized());
    }
}
