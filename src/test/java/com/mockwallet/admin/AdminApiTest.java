package com.mockwallet.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.TransferService;
import com.mockwallet.wallet.repository.WalletRepository;
import jakarta.persistence.EntityManager;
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
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Admin features end to end on mock_ewallet_test. Rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class AdminApiTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired WalletRepository wallets;
    @Autowired JwtService jwt;
    @Autowired CashService cashService;
    @Autowired TransferService transferService;
    @Autowired EntityManager em;
    @Autowired StringRedisTemplate redis;

    RegisterResponse alice, bob, admin;
    String adminBearer;

    @BeforeEach
    void setUp() {
        Objects.requireNonNull(redis.getConnectionFactory()).getConnection().serverCommands().flushDb();
        alice = AdminTestSupport.register(registrationService, "03", "Alice Admin-Test");
        bob = AdminTestSupport.register(registrationService, "03", "Bob Admin-Test");
        admin = AdminTestSupport.withRole(AdminTestSupport.register(registrationService, "03", "Admin"), UserRole.ADMIN, users);
        adminBearer = AdminTestSupport.bearer(jwt, admin, "ADMIN");
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("500"), null, "seed", key()));
    }

    // ------------------------------------------------------------------ users

    @Test
    void searchUsersByPhonePrefixAndStatusWithPaging() throws Exception {
        adminGet("/api/v1/admin/users?phone=" + alice.phone() + "&size=5")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].phone").value(alice.phone()))
                .andExpect(jsonPath("$.data.items[0].passwordHash").doesNotExist());
        // .param(): the value is sent exactly once-encoded ("+" -> %2B), like a correct client does
        mvc.perform(get("/api/v1/admin/users").param("phone", "+84" + alice.phone().substring(1))
                        .header("Authorization", adminBearer))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        // "%" and "_" must be matched literally, not as wildcards ("0%" would otherwise match everyone)
        mvc.perform(get("/api/v1/admin/users").param("phone", "0%").header("Authorization", adminBearer))
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(get("/api/v1/admin/users").param("phone", "0_").header("Authorization", adminBearer))
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(get("/api/v1/admin/users").param("phone", "0").param("size", "1").header("Authorization", adminBearer))
                .andExpect(jsonPath("$.data.totalElements").value(org.hamcrest.Matchers.greaterThan(1))); // control: plain prefix works
        adminGet("/api/v1/admin/users?status=LOCKED&phone=" + alice.phone()).andExpect(jsonPath("$.data.totalElements").value(0));
        adminGet("/api/v1/admin/users?status=HACKED").andExpect(status().isBadRequest());
        adminGet("/api/v1/admin/users?size=101").andExpect(status().isBadRequest());
    }

    @Test
    void userDetailShowsWalletButNoSecrets() throws Exception {
        adminGet("/api/v1/admin/users/" + alice.userId())
                .andExpect(jsonPath("$.data.user.phone").value(alice.phone()))
                .andExpect(jsonPath("$.data.pinSet").value(false))
                .andExpect(jsonPath("$.data.wallet.balance").value("500.0000"))
                .andExpect(jsonPath("$.data.user.pinHash").doesNotExist());
        adminGet("/api/v1/admin/users/" + UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void lockedUserCannotLogInOrTransferUntilUnlocked() throws Exception {
        String key = key();
        adminPost("/api/v1/admin/users/" + alice.userId() + "/lock", key)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("LOCKED"));
        adminPost("/api/v1/admin/users/" + alice.userId() + "/lock", key)            // retry
                .andExpect(status().isOk()).andExpect(header().string("X-Idempotency-Replayed", "true"));

        login(alice).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_NOT_ACTIVE"));
        // Her old token still authenticates, but every write re-checks the status in the DB.
        assertThatThrownBy(() -> transferService.transferMoney(
                new TransferCommand(alice.userId(), bob.phone(), BigDecimal.ONE, null, "t", key())))
                .hasMessageContaining("not active");

        adminPost("/api/v1/admin/users/" + alice.userId() + "/unlock", key()).andExpect(jsonPath("$.data.status").value("ACTIVE"));
        login(alice).andExpect(status().isOk());
    }

    @Test
    void adminCannotLockThemself() throws Exception {
        adminPost("/api/v1/admin/users/" + admin.userId() + "/lock", key())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CANNOT_LOCK_SELF"));
    }

    @Test
    void anotherAdministratorCannotBeLockedThroughTheApi() throws Exception {
        RegisterResponse other = AdminTestSupport.withRole(
                AdminTestSupport.register(registrationService, "03", "Other admin"), UserRole.ADMIN, users);
        adminPost("/api/v1/admin/users/" + other.userId() + "/lock", key())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CANNOT_LOCK_ADMIN"));
    }

    // ------------------------------------------------------------------ audit log

    @Test
    void everyAdminWriteIsAuditedOnceWithWhoWhatWhenWhy() throws Exception {
        String key = key();
        adminPostWithReason("/api/v1/admin/users/" + alice.userId() + "/lock", key, "Spam reports").andExpect(status().isOk());
        adminPostWithReason("/api/v1/admin/users/" + alice.userId() + "/lock", key, "Spam reports")   // replay
                .andExpect(header().string("X-Idempotency-Replayed", "true"));
        adminPost("/api/v1/admin/users/" + alice.userId() + "/unlock", key()).andExpect(status().isOk());   // no body: no reason
        adminPostWithReason("/api/v1/admin/wallets/" + bob.walletId() + "/freeze", key(), "Chargeback").andExpect(status().isOk());
        reverse(transfer(alice, alice2(), "5")).andExpect(status().isCreated());

        // One test transaction = one now(): every row has the same created_at, so no order is asserted.
        String lock = "$.data.items[?(@.action == 'USER_LOCK')]";
        adminGet("/api/v1/admin/audit-log?targetId=" + alice.userId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))          // the replay added nothing
                .andExpect(jsonPath(lock + ".reason").value(org.hamcrest.Matchers.contains("Spam reports")))
                .andExpect(jsonPath(lock + ".adminId").value(org.hamcrest.Matchers.contains(admin.userId().toString())))
                .andExpect(jsonPath(lock + ".details.from").value(org.hamcrest.Matchers.contains("ACTIVE")))
                .andExpect(jsonPath(lock + ".details.to").value(org.hamcrest.Matchers.contains("LOCKED")))
                .andExpect(jsonPath("$.data.items[?(@.action == 'USER_UNLOCK')]").value(org.hamcrest.Matchers.hasSize(1)));
        adminGet("/api/v1/admin/audit-log?targetId=" + bob.walletId())
                .andExpect(jsonPath("$.data.items[0].action").value("WALLET_FREEZE"))
                .andExpect(jsonPath("$.data.items[0].reason").value("Chargeback"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("balance"))));
        adminGet("/api/v1/admin/audit-log?adminId=" + admin.userId() + "&action=TRANSACTION_REVERSE")
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].reason").value("test"));

        // A reason longer than the column is a 400, not a 500.
        adminPostWithReason("/api/v1/admin/users/" + bob.userId() + "/lock", key(), "x".repeat(256))
                .andExpect(status().isBadRequest());
        // Not for users.
        mvc.perform(get("/api/v1/admin/audit-log").header("Authorization", AdminTestSupport.bearer(jwt, alice, "USER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void auditLogIsAppendOnly() throws Exception {
        adminPost("/api/v1/admin/users/" + alice.userId() + "/lock", key()).andExpect(status().isOk());
        assertThatThrownBy(() -> em.createNativeQuery("UPDATE admin_audit_log SET reason = 'edited'").executeUpdate())
                .hasStackTraceContaining("append-only");
    }

    @Test
    void theDatabaseRefusesASecondReversalOfTheSameTransaction() throws Exception {
        UUID original = transfer(alice, bob, "5");
        reverse(original).andExpect(status().isCreated());
        // Bypass the service (row lock + status check): the unique index is the last line of defence.
        assertThatThrownBy(() -> em.createNativeQuery("""
                        INSERT INTO transactions (type, status, amount, initiated_by, reversal_of_id)
                        VALUES ('REVERSAL', 'COMPLETED', 5, :admin, :original)
                        """).setParameter("admin", admin.userId()).setParameter("original", original).executeUpdate())
                .hasStackTraceContaining("uq_tx_reversal_of");
    }

    // ------------------------------------------------------------------ wallets

    @Test
    void frozenWalletCanNeitherSendNorReceiveUntilUnfrozen() throws Exception {
        adminPost("/api/v1/admin/wallets/" + bob.walletId() + "/freeze", key())
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("FROZEN"));

        assertThatThrownBy(() -> transfer(alice, bob, "10")).extracting("errorCode").hasToString("WALLET_NOT_ACTIVE");
        adminPost("/api/v1/admin/wallets/" + alice.walletId() + "/freeze", key()).andExpect(status().isOk());
        assertThatThrownBy(() -> transfer(alice, bob, "10")).extracting("errorCode").hasToString("WALLET_NOT_ACTIVE");

        adminPost("/api/v1/admin/wallets/" + alice.walletId() + "/unfreeze", key()).andExpect(status().isOk());
        adminPost("/api/v1/admin/wallets/" + bob.walletId() + "/unfreeze", key()).andExpect(status().isOk());
        transfer(alice, bob, "10");
        assertThat(wallets.findById(bob.walletId()).orElseThrow().getBalance()).isEqualByComparingTo("10");
    }

    @Test
    void systemWalletsCannotBeFrozen() throws Exception {
        UUID cash = wallets.findIdBySystemCode("SYSTEM_CASH").orElseThrow();
        adminPost("/api/v1/admin/wallets/" + cash + "/freeze", key())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SYSTEM_WALLET_PROTECTED"));
    }

    // ------------------------------------------------------------------ reversal vs wallet status

    @Test
    void reversalIsAllowedOnFrozenWalletsButNotOnClosedOnes() throws Exception {
        UUID t1 = transfer(alice, bob, "50");
        adminPost("/api/v1/admin/wallets/" + bob.walletId() + "/freeze", key()).andExpect(status().isOk());
        reverse(t1).andExpect(status().isCreated()); // fraud workflow: freeze, then reverse out of it

        UUID t2 = transfer(alice, alice2(), "20");
        em.createNativeQuery("UPDATE wallets SET status = 'CLOSED' WHERE id = :w")
                .setParameter("w", wallets.findIdByUserIdAndCurrency(lastReceiver.userId(), "VND").orElseThrow()).executeUpdate();
        reverse(t2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WALLET_NOT_ACTIVE"));
    }

    // ------------------------------------------------------------------ transactions search + stats

    @Test
    void transactionSearchFiltersWithBoundParameters() throws Exception {
        UUID t = transfer(alice, bob, "42.5");
        adminGet("/api/v1/admin/transactions?walletId=" + bob.walletId() + "&type=TRANSFER&minAmount=42&maxAmount=43")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].transactionId").value(t.toString()))
                .andExpect(jsonPath("$.data.items[0].amount").value("42.5000"));
        adminGet("/api/v1/admin/transactions?walletId=" + alice.walletId() + "&type=CASH_IN")
                .andExpect(jsonPath("$.data.totalElements").value(1));
        adminGet("/api/v1/admin/transactions?walletId=" + bob.walletId() + "&status=REVERSED")
                .andExpect(jsonPath("$.data.totalElements").value(0));
        // hostile input never reaches SQL: it fails type conversion first
        adminGet("/api/v1/admin/transactions?type=TRANSFER';DROP TABLE transactions;--").andExpect(status().isBadRequest());
        adminGet("/api/v1/admin/transactions?walletId=1 OR 1=1").andExpect(status().isBadRequest());
        adminGet("/api/v1/admin/transactions?from=2026-11-03T00:00:00Z&to=2026-11-01T00:00:00Z").andExpect(status().isBadRequest());
    }

    @Test
    void transactionDetailShowsLedgerLinesAndTheReversal() throws Exception {
        UUID t = transfer(alice, bob, "12");
        adminGet("/api/v1/admin/transactions/" + t)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.ledger.length()").value(2))
                .andExpect(jsonPath("$.data.ledger[?(@.direction=='DEBIT')].walletId").value(alice.walletId().toString()))
                .andExpect(jsonPath("$.data.ledger[?(@.direction=='CREDIT')].amount").value("12.0000"))
                .andExpect(jsonPath("$.data.reversedByTransactionId").doesNotExist());

        String reversal = json.readTree(reverse(t).andReturn().getResponse().getContentAsString())
                .at("/data/reversalTransactionId").asText();
        adminGet("/api/v1/admin/transactions/" + t)
                .andExpect(jsonPath("$.data.transaction.status").value("REVERSED"))
                .andExpect(jsonPath("$.data.reversedByTransactionId").value(reversal));
        adminGet("/api/v1/admin/transactions/" + UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void statsAreAggregatesConsistentWithTheDatabase() throws Exception {
        transfer(alice, bob, "30");
        em.flush();
        long users = ((Number) em.createNativeQuery("SELECT COUNT(*) FROM users").getSingleResult()).longValue();
        BigDecimal userTotal = (BigDecimal) em.createNativeQuery(
                "SELECT COALESCE(SUM(balance),0) FROM wallets WHERE wallet_type='USER'").getSingleResult();

        JsonNode d = json.readTree(adminGet("/api/v1/admin/transactions/stats").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("data");

        assertThat(d.get("zone").asText()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(d.at("/users/total").asLong()).isEqualTo(users);
        assertThat(new BigDecimal(d.at("/wallets/totalUserBalance").asText())).isEqualByComparingTo(userTotal);
        assertThat(new BigDecimal(d.at("/wallets/sumOfAllWallets").asText())).isEqualByComparingTo("0");
        assertThat(new BigDecimal(d.at("/wallets/systemCashBalance").asText()))
                .isEqualByComparingTo(userTotal.add(new BigDecimal(d.at("/wallets/systemFeeBalance").asText())).negate());
        BigDecimal debit = new BigDecimal(d.at("/ledger/totalDebit").asText());
        assertThat(debit).isPositive().isEqualByComparingTo(new BigDecimal(d.at("/ledger/totalCredit").asText()));
        assertThat(debit).isEqualByComparingTo((BigDecimal) em.createNativeQuery(
                "SELECT SUM(amount) FROM ledger_entries WHERE direction = 'DEBIT'").getSingleResult());
        String today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).toString();
        JsonNode todayRow = null;
        for (JsonNode row : d.get("daily")) if (row.get("day").asText().equals(today)) todayRow = row;
        assertThat(todayRow).isNotNull();
        assertThat(todayRow.get("transactionCount").asLong()).isGreaterThanOrEqualTo(2);
        adminGet("/api/v1/admin/transactions/stats?from=2026-11-03&to=2026-11-01").andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ helpers

    private RegisterResponse lastReceiver;

    private RegisterResponse alice2() {
        lastReceiver = AdminTestSupport.register(registrationService, "03", "Carol Admin-Test");
        return lastReceiver;
    }

    private UUID transfer(RegisterResponse from, RegisterResponse to, String amount) {
        return transferService.transferMoney(new TransferCommand(from.userId(), to.phone(), new BigDecimal(amount),
                null, "t", key())).response().transactionId();
    }

    private ResultActions reverse(UUID txId) throws Exception {
        return mvc.perform(post("/api/v1/admin/transactions/" + txId + "/reverse").header("Authorization", adminBearer)
                .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"test\"}"));
    }

    private ResultActions adminGet(String url) throws Exception {
        return mvc.perform(get(url).header("Authorization", adminBearer));
    }

    private ResultActions adminPost(String url, String key) throws Exception {
        return mvc.perform(post(url).header("Authorization", adminBearer).header("X-Idempotency-Key", key));
    }

    private ResultActions adminPostWithReason(String url, String key, String reason) throws Exception {
        return mvc.perform(post(url).header("Authorization", adminBearer).header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("reason", reason))));
    }

    private ResultActions login(RegisterResponse u) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"%s\",\"password\":\"secret123\"}".formatted(u.phone())));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
