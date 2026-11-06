package com.mockwallet.transaction.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.TransferService;
import com.mockwallet.wallet.repository.WalletRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Balance, history (keyset) and transaction detail over HTTP, real PostgreSQL.
 * Each test rolls back. Hibernate statistics are on to count SQL statements.
 */
@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=WARN"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class TransactionQueryApiTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RegistrationService registrationService;
    @Autowired JwtService jwtService;
    @Autowired CashService cashService;
    @Autowired TransferService transferService;
    @Autowired WalletRepository wallets;
    @Autowired EntityManager em;
    @Autowired EntityManagerFactory emf;

    RegisterResponse alice, bob, carol;
    UUID cashWallet;

    @BeforeEach
    void setUp() {
        alice = register("Alice Nguyen");
        bob = register("Bob Tran");
        carol = register("Carol Le");
        cashWallet = wallets.findIdBySystemCode("SYSTEM_CASH").orElseThrow();
    }

    // ------------------------------------------------------------------ balance

    @Test
    void walletEndpointReturnsBalanceWithNoStore() throws Exception {
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("123.45"), null, "seed", key()));
        em.flush();

        get(alice, "/api/v1/wallet")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.data.walletId").value(alice.walletId().toString()))
                .andExpect(jsonPath("$.data.balance").value("123.4500"))
                .andExpect(jsonPath("$.data.currency").value("VND"));
    }

    // ------------------------------------------------------------------ keyset pagination

    @Test
    void pagingWalksEveryEntryOnceInOrderEvenWithIdenticalTimestamps() throws Exception {
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.MICROS);
        insertCashIns(alice, 10, t0);                                   // 10 rows share t0
        insertCashIns(alice, 10, t0.minusSeconds(60));                  // 10 rows share t0-60s
        for (int i = 1; i <= 5; i++) insertCashIns(alice, 1, t0.minusSeconds(600 + i));
        em.flush();

        List<String> expected = em.createNativeQuery("""
                        SELECT id::text FROM ledger_entries WHERE wallet_id = :w
                        ORDER BY created_at DESC, id DESC""")
                .setParameter("w", alice.walletId()).getResultList();
        assertThat(expected).hasSize(25);

        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = json.readTree(get(alice, "/api/v1/wallet/transactions?limit=7"
                            + (cursor == null ? "" : "&cursor=" + cursor))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andReturn().getResponse().getContentAsString()).get("data");
            page.get("items").forEach(item -> seen.add(item.get("entryId").asText()));
            cursor = page.get("hasMore").asBoolean() ? page.get("nextCursor").asText() : null;
            pages++;
        } while (cursor != null);

        assertThat(pages).isEqualTo(4);                 // 7 + 7 + 7 + 4; page 1 ends inside the t0 group
        assertThat(seen).doesNotHaveDuplicates().containsExactlyElementsOf(expected);
    }

    @Test
    void historyIsOneSqlStatementWhateverThePageSize() throws Exception {
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.MICROS);
        for (int i = 0; i < 30; i++) insertCashIns(alice, 1, t0.minusSeconds(i));
        em.flush();
        em.clear();
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();

        stats.clear();
        get(alice, "/api/v1/wallet/transactions?limit=5").andExpect(status().isOk());
        long small = stats.getPrepareStatementCount();

        stats.clear();
        get(alice, "/api/v1/wallet/transactions?limit=30").andExpect(status().isOk());
        long large = stats.getPrepareStatementCount();

        System.out.printf("history SQL statements: limit=5 -> %d, limit=30 -> %d%n", small, large);
        assertThat(small).isEqualTo(1);
        assertThat(large).isEqualTo(small); // no per-row queries (no N+1)
    }

    @Test
    void historyShowsDirectionAndMaskedCounterpartyNeverFullName() throws Exception {
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("500"), null, "seed", key()));
        transferService.transferMoney(new TransferCommand(alice.userId(), bob.phone(), new BigDecimal("120"),
                null, "lunch", key()));
        em.flush();

        String body = get(alice, "/api/v1/wallet/transactions").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].type").value("TRANSFER"))
                .andExpect(jsonPath("$.data.items[0].direction").value("OUT"))
                .andExpect(jsonPath("$.data.items[0].amount").value("120.0000"))
                .andExpect(jsonPath("$.data.items[0].balanceAfter").value("380.0000"))
                .andExpect(jsonPath("$.data.items[0].counterparty").value(masked(bob.phone())))
                .andExpect(jsonPath("$.data.items[1].type").value("CASH_IN"))
                .andExpect(jsonPath("$.data.items[1].direction").value("IN"))
                .andExpect(jsonPath("$.data.items[1].counterparty").value("LINKED_BANK"))
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("Bob Tran").doesNotContain(bob.phone());

        get(bob, "/api/v1/wallet/transactions")
                .andExpect(jsonPath("$.data.items[0].direction").value("IN"))
                .andExpect(jsonPath("$.data.items[0].counterparty").value(masked(alice.phone())));
    }

    @Test
    void historyCanBeFilteredByTypeDirectionAndTimeRange() throws Exception {
        Instant t1 = Instant.parse("2026-01-10T03:00:00Z");
        Instant t2 = Instant.parse("2026-02-10T03:00:00Z");
        insertCashIns(alice, 2, t1);
        insertCashIns(alice, 1, t2);
        em.flush();
        em.clear();   // the wallet entity cached by registration still has balance 0 (balance was changed in SQL)
        transferService.transferMoney(new TransferCommand(alice.userId(), bob.phone(), new BigDecimal("1"), null, "x", key()));
        em.flush();

        get(alice, "/api/v1/wallet/transactions?type=CASH_IN")
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[*].type").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("CASH_IN"))));
        get(alice, "/api/v1/wallet/transactions?direction=OUT")
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].type").value("TRANSFER"));
        get(alice, "/api/v1/wallet/transactions?from=2026-01-01T00:00:00Z&to=2026-02-01T00:00:00Z")
                .andExpect(jsonPath("$.data.items.length()").value(2));
        // Filters and the cursor work together: page 1 of 1, then page 2 of the same filter.
        String page1 = get(alice, "/api/v1/wallet/transactions?type=CASH_IN&limit=2")
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.hasMore").value(true))
                .andReturn().getResponse().getContentAsString();
        String cursor = json.readTree(page1).at("/data/nextCursor").asText();
        get(alice, "/api/v1/wallet/transactions?type=CASH_IN&limit=2&cursor=" + cursor)
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false));

        get(alice, "/api/v1/wallet/transactions?direction=SIDEWAYS").andExpect(status().isBadRequest());
        get(alice, "/api/v1/wallet/transactions?type=GIFT").andExpect(status().isBadRequest());
        get(alice, "/api/v1/wallet/transactions?from=2026-02-01T00:00:00Z&to=2026-01-01T00:00:00Z")
                .andExpect(status().isBadRequest());
    }

    @Test
    void badLimitOrCursorIs400() throws Exception {
        get(alice, "/api/v1/wallet/transactions?limit=101").andExpect(status().isBadRequest());
        get(alice, "/api/v1/wallet/transactions?limit=0").andExpect(status().isBadRequest());
        get(alice, "/api/v1/wallet/transactions?limit=abc").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        get(alice, "/api/v1/wallet/transactions?cursor=not-a-cursor").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid cursor"));
    }

    // ------------------------------------------------------------------ detail + 404

    @Test
    void bothPartiesSeeTheTransferAnyoneElseGets404() throws Exception {
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("500"), null, "seed", key()));
        UUID txId = transferService.transferMoney(new TransferCommand(alice.userId(), bob.phone(),
                new BigDecimal("75"), null, "rent", key())).response().transactionId();
        em.flush();

        get(alice, "/api/v1/transactions/" + txId).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.data.direction").value("OUT"))
                .andExpect(jsonPath("$.data.amount").value("75.0000"))
                .andExpect(jsonPath("$.data.counterparty").value(masked(bob.phone())));
        get(bob, "/api/v1/transactions/" + txId).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.direction").value("IN"));

        String notYours = get(carol, "/api/v1/transactions/" + txId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        String missing = get(carol, "/api/v1/transactions/" + UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        // Same code and detail: carol cannot tell "exists but not mine" from "does not exist"
        assertThat(json.readTree(notYours).get("detail")).isEqualTo(json.readTree(missing).get("detail"));

        get(carol, "/api/v1/transactions/not-a-uuid").andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions get(RegisterResponse user, String url) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url)
                .header("Authorization", "Bearer " + jwtService.issue(user.userId(), "USER").token()));
    }

    private RegisterResponse register(String name) {
        String phone = "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static String masked(String phone) {
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }

    /**
     * Balanced CASH_IN rows with a FIXED created_at (the app always stamps "now", so ties need SQL).
     * Wallet balances are moved too, so ledger and cache stay reconciled. Rolled back after the test.
     */
    private void insertCashIns(RegisterResponse user, int count, Instant at) {
        for (int i = 0; i < count; i++) {
            UUID tx = UUID.randomUUID();
            em.createNativeQuery("""
                    INSERT INTO transactions (id, type, status, amount, currency, source_wallet_id,
                                              destination_wallet_id, initiated_by, completed_at, created_at)
                    VALUES (:id, 'CASH_IN', 'COMPLETED', 1, 'VND', :cash, :w, :u, :at, :at)""")
                    .setParameter("id", tx).setParameter("cash", cashWallet).setParameter("w", user.walletId())
                    .setParameter("u", user.userId()).setParameter("at", at).executeUpdate();
            em.createNativeQuery("""
                    INSERT INTO ledger_entries (transaction_id, wallet_id, currency, direction, amount,
                                                balance_after, created_at, updated_at)
                    VALUES (:tx, :cash, 'VND', 'DEBIT', 1, 0, :at, :at),
                           (:tx, :w, 'VND', 'CREDIT', 1, 0, :at, :at)""")
                    .setParameter("tx", tx).setParameter("cash", cashWallet).setParameter("w", user.walletId())
                    .setParameter("at", at).executeUpdate();
        }
        em.createNativeQuery("UPDATE wallets SET balance = balance + :n WHERE id = :w")
                .setParameter("n", count).setParameter("w", user.walletId()).executeUpdate();
        em.createNativeQuery("UPDATE wallets SET balance = balance - :n WHERE id = :w")
                .setParameter("n", count).setParameter("w", cashWallet).executeUpdate();
    }
}
