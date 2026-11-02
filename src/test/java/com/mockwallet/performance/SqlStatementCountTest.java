package com.mockwallet.performance;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.TransactionQueryService;
import com.mockwallet.transaction.service.TransferService;
import com.mockwallet.wallet.service.WalletService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Baseline for docs/performance.md: how many SQL statements each operation runs (Hibernate
 * statistics). None of them may grow with data size or page size (no N+1). Rolled back.
 */
@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=WARN"})
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class SqlStatementCountTest {

    @Autowired RegistrationService registrationService;
    @Autowired PinService pinService;
    @Autowired CashService cashService;
    @Autowired TransferService transferService;
    @Autowired TransactionQueryService queryService;
    @Autowired WalletService walletService;
    @Autowired EntityManager em;
    @Autowired EntityManagerFactory emf;

    @Test
    void statementsPerOperation() {
        RegisterResponse a = register();
        RegisterResponse b = register();
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        Map<String, Long> counts = new LinkedHashMap<>();

        counts.put("cash-in (service)", measure(stats, () ->
                cashService.cashIn(new CashCommand(a.userId(), new BigDecimal("1000"), null, "s", key()))));
        counts.put("transfer (service, no PIN)", measure(stats, () ->
                transferService.transferMoney(new TransferCommand(a.userId(), b.phone(), BigDecimal.ONE, null, "t", key()))));
        counts.put("transfer #2 (same users)", measure(stats, () ->
                transferService.transferMoney(new TransferCommand(a.userId(), b.phone(), BigDecimal.ONE, null, "t", key()))));
        counts.put("transfer replay (same key)", measure(stats, () -> {
            String k = key();
            transferService.transferMoney(new TransferCommand(a.userId(), b.phone(), BigDecimal.ONE, null, "t", k));
            em.flush();
            stats.clear();
            return transferService.transferMoney(new TransferCommand(a.userId(), b.phone(), BigDecimal.ONE, null, "t", k));
        }));
        counts.put("history page (limit 20)", measure(stats, () -> queryService.history(a.userId(), 20, null)));
        counts.put("history page (limit 100)", measure(stats, () -> queryService.history(a.userId(), 100, null)));
        counts.put("wallet balance", measure(stats, () -> walletService.getWalletView(a.userId(), "VND")));

        counts.forEach((op, n) -> System.out.printf("SQL statements | %-28s | %d%n", op, n));
        assertThat(counts.get("history page (limit 100)")).isEqualTo(counts.get("history page (limit 20)"));
        assertThat(counts.get("transfer #2 (same users)")).isEqualTo(counts.get("transfer (service, no PIN)"));
    }

    private long measure(Statistics stats, Supplier<Object> op) {
        em.flush();
        em.clear();
        stats.clear();
        op.get();
        em.flush(); // count the deferred UPDATE/INSERTs too
        return stats.getPrepareStatementCount();
    }

    private RegisterResponse register() {
        String phone = "09" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, "Count"));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
