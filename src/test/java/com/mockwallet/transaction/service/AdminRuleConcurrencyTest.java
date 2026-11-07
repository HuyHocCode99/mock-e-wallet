package com.mockwallet.transaction.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.transaction.dto.FeeRuleRequest;
import com.mockwallet.transaction.repository.FeeRuleRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 20, F7: an admin edit locks the rule row, so a second edit of the same rule waits and then
 * starts from the first one's result (its audit "before" is not stale). The rule used is inactive
 * and outside any real amount range, so no other test is affected.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class AdminRuleConcurrencyTest {

    @Autowired AdminRuleService adminRuleService;
    @Autowired FeeRuleRepository feeRules;
    @Autowired RegistrationService registrationService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    @Test
    void secondEditOfTheSameRuleWaitsForTheFirst() throws Exception {
        UUID admin = admin();
        UUID ruleId = UUID.fromString(adminRuleService.createFeeRule(admin, rule("5000"), key()).body().at("/data/id").asText());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> firstEdit = pool.submit(() -> new TransactionTemplate(txManager).executeWithoutResult(s -> {
                feeRules.findByIdForUpdate(ruleId).orElseThrow().setFlatAmount(new BigDecimal("6000"));
                held.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> secondEdit = pool.submit(() -> adminRuleService.updateFeeRule(admin, ruleId, rule("7000"), key()));
            Thread.sleep(500);
            assertThat(secondEdit.isDone()).as("the second edit must wait for the rule row").isFalse();

            release.countDown();
            firstEdit.get(10, TimeUnit.SECONDS);
            secondEdit.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(feeRules.findById(ruleId).orElseThrow().getFlatAmount()).isEqualByComparingTo("7000");
        // The audit "before" of the second edit is the FIRST edit's result, not the stale 5000.
        String before = jdbc.queryForObject("""
                SELECT details -> 'before' ->> 'flatAmount' FROM admin_audit_log
                 WHERE target_id = ? AND action = 'FEE_RULE_UPDATE'
                """, String.class, ruleId);
        assertThat(new BigDecimal(before)).isEqualByComparingTo("6000");
    }

    /** Inactive CASH_IN rule on an amount range nothing else uses. */
    private static FeeRuleRequest rule(String flat) {
        return new FeeRuleRequest("CASH_IN", "VND", "FLAT", new BigDecimal(flat), null,
                new BigDecimal("123456000"), new BigDecimal("123457000"), null, null, false, null, null);
    }

    private UUID admin() {
        String phone = "05" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        UUID id = registrationService.register(new RegisterRequest(phone, "secret123", null, "Rule admin")).userId();
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", id);
        return id;
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
