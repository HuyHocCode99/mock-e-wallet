package com.mockwallet.transaction.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.service.LedgerLine;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.repository.WalletRepository;
import com.mockwallet.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.mockwallet.infrastructure.idempotency.IdempotentResult;

/**
 * POST /api/v1/transfers end to end: real filter chain, real BCrypt, real PostgreSQL.
 * Not @Transactional: TransferFacade must run outside a transaction, so data is committed
 * to mock_ewallet_test (ledger rows cannot be deleted by design).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class TransferApiTest {

    static final String PIN = "482915";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RegistrationService registrationService;
    @Autowired PinService pinService;
    @Autowired JwtService jwtService;
    @Autowired WalletService walletService;
    @Autowired LedgerService ledgerService;
    @Autowired WalletRepository wallets;
    @Autowired TransactionRepository transactions;
    @Autowired PlatformTransactionManager txManager;

    RegisterResponse sender, receiver;
    String bearer;

    @BeforeEach
    void setUp() {
        sender = register();
        receiver = register();
        pinService.setPin(sender.userId(), null, PIN);
        cashIn(sender, new BigDecimal("1000"));
        bearer = "Bearer " + jwtService.issue(sender.userId(), "USER").token();
    }

    // ------------------------------------------------------------------ happy path + replay

    @Test
    void successfulTransferReturns201AndMovesMoney() throws Exception {
        transfer(UUID.randomUUID().toString(), "300.5", PIN)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(IdempotentResult.REPLAYED_HEADER))
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.amount").value("300.5000"))          // money as string
                .andExpect(jsonPath("$.data.senderBalanceAfter").value("699.5000"))
                .andExpect(jsonPath("$.data.receiverPhone").value(receiver.phone()))
                .andExpect(jsonPath("$.data.transactionId").isNotEmpty());

        assertThat(balance(sender)).isEqualByComparingTo("699.5");
        assertThat(balance(receiver)).isEqualByComparingTo("300.5");
    }

    @Test
    void retryWithSameKeyReturnsSameStatusAndBodyWithoutMovingMoneyAgain() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = transfer(key, "100", PIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long txCount = transactions.count();

        String second = transfer(key, "100", PIN)
                .andExpect(status().isCreated())
                .andExpect(header().string(IdempotentResult.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        // Same JSON (JSONB may reorder keys, so compare as trees, not strings)
        assertThat(json.readTree(second)).isEqualTo(json.readTree(first));
        assertThat(transactions.count()).isEqualTo(txCount);
        assertThat(balance(sender)).isEqualByComparingTo("900");
        assertThat(balance(receiver)).isEqualByComparingTo("100");
    }

    @Test
    void sameKeyWithDifferentAmountIs409() throws Exception {
        String key = UUID.randomUUID().toString();
        transfer(key, "100", PIN).andExpect(status().isCreated());

        transfer(key, "200", PIN)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.instance").value("/api/v1/transfers"));
        assertThat(balance(sender)).isEqualByComparingTo("900");
    }

    @Test
    void receiverCanBeGivenInPlus84Form() throws Exception {
        String body = """
                {"receiverPhone":"+84%s","amount":10,"pin":"%s"}""".formatted(receiver.phone().substring(1), PIN);
        mvc.perform(post("/api/v1/transfers").header("Authorization", bearer)
                        .header(IdempotentResult.IDEMPOTENCY_HEADER, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        assertThat(balance(receiver)).isEqualByComparingTo("10");
    }

    // ------------------------------------------------------------------ rejections

    @Test
    void missingIdempotencyHeaderIs400() throws Exception {
        mvc.perform(post("/api/v1/transfers").header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON).content(body("10", PIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_HEADER"));
    }

    @Test
    void tooLongIdempotencyHeaderIs400() throws Exception {
        transfer("k".repeat(129), "10", PIN)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void missingTokenIs401() throws Exception {
        mvc.perform(post("/api/v1/transfers").header(IdempotentResult.IDEMPOTENCY_HEADER, "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(body("10", PIN)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void wrongPinIs403AndNothingMoves() throws Exception {
        transfer(UUID.randomUUID().toString(), "10", "730264")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_PIN"));
        assertThat(balance(sender)).isEqualByComparingTo("1000");
    }

    @Test
    void userWithoutPinGets403PinNotSet() throws Exception {
        String receiverBearer = "Bearer " + jwtService.issue(receiver.userId(), "USER").token();
        mvc.perform(post("/api/v1/transfers").header("Authorization", receiverBearer)
                        .header(IdempotentResult.IDEMPOTENCY_HEADER, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receiverPhone\":\"%s\",\"amount\":1,\"pin\":\"482915\"}".formatted(sender.phone())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_NOT_SET"));
    }

    @Test
    void invalidBodyIs400WithFieldErrors() throws Exception {
        transfer(UUID.randomUUID().toString(), "0", "12")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.amount").exists())
                .andExpect(jsonPath("$.errors.pin").exists());
        transfer(UUID.randomUUID().toString(), "1.00001", PIN)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").exists());
    }

    @Test
    void insufficientFundsIs422WithoutLeakingBalance() throws Exception {
        String body = transfer(UUID.randomUUID().toString(), "5000", PIN)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("1000").doesNotContain("available");
    }

    // ------------------------------------------------------------------ helpers

    private String body(String amount, String pin) {
        return "{\"receiverPhone\":\"%s\",\"amount\":%s,\"description\":\"test\",\"pin\":\"%s\"}"
                .formatted(receiver.phone(), amount, pin);
    }

    private ResultActions transfer(String key, String amount, String pin) throws Exception {
        MockHttpServletRequestBuilder req = post("/api/v1/transfers")
                .header("Authorization", bearer)
                .header(IdempotentResult.IDEMPOTENCY_HEADER, key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(amount, pin));
        return mvc.perform(req);
    }

    private RegisterResponse register() {
        String phone = "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, "Api Test"));
    }

    private BigDecimal balance(RegisterResponse user) {
        return wallets.findById(user.walletId()).orElseThrow().getBalance();
    }

    private void cashIn(RegisterResponse user, BigDecimal amount) {
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            UUID cash = wallets.findAll().stream()
                    .filter(w -> "SYSTEM_CASH".equals(w.getSystemCode())).findFirst().orElseThrow().getId();
            walletService.lockInOrder(List.of(cash, user.walletId()));
            BigDecimal cashAfter = walletService.debit(cash, amount);
            BigDecimal walletAfter = walletService.credit(user.walletId(), amount);
            Transaction tx = transactions.saveAndFlush(Transaction.builder()
                    .type(TransactionType.CASH_IN).status(TransactionStatus.COMPLETED)
                    .amount(amount).initiatedBy(user.userId()).destinationWalletId(user.walletId()).build());
            ledgerService.post(tx.getId(), List.of(
                    new LedgerLine(cash, "VND", EntryDirection.DEBIT, amount, cashAfter),
                    new LedgerLine(user.walletId(), "VND", EntryDirection.CREDIT, amount, walletAfter)));
        });
    }
}
