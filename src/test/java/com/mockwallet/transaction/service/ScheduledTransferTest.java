package com.mockwallet.transaction.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.ledger.service.ReconciliationService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.entity.ScheduleStatus;
import com.mockwallet.transaction.entity.ScheduleType;
import com.mockwallet.transaction.entity.ScheduledTransfer;
import com.mockwallet.transaction.repository.ScheduledTransferRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Scheduled transfers on the real test database. The scheduler job is off in tests; the runner is
 * called directly ("an instance polls now"). Schedules are inserted already due (next_run_at in the
 * past) instead of waiting for the clock. Only this class creates schedules, so leftovers are
 * cancelled before each test to keep "what is due" deterministic.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class ScheduledTransferTest {

    @Autowired ScheduledTransferRunner runner;
    @Autowired ScheduledRunExecutor executor;
    @Autowired ScheduledTransferRepository schedules;
    @Autowired ScheduleProperties properties;
    @Autowired ScheduledTransferService scheduledTransferService;
    @Autowired CashService cashService;
    @Autowired RegistrationService registrationService;
    @Autowired PinService pinService;
    @Autowired ReconciliationService reconciliationService;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    RegisterResponse alice;
    RegisterResponse bob;

    @BeforeEach
    void setUp() {
        jdbc.update("UPDATE scheduled_transfers SET status = 'CANCELLED' WHERE status IN ('ACTIVE', 'PAUSED')");
        alice = register("Alice");
        bob = register("Bob");
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("1000"), null, "seed", key()));
    }

    @AfterEach
    void tearDown() {
        jdbc.update("UPDATE scheduled_transfers SET status = 'CANCELLED' WHERE status IN ('ACTIVE', 'PAUSED')");
    }

    // ------------------------------------------------------------------ ONCE

    @Test
    void onceRunsExactlyOnceWithTheDerivedIdempotencyKey() {
        Instant runAt = Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.SECONDS);
        ScheduledTransfer s = once("300", runAt);

        assertThat(runner.runDueBatch(10)).isEqualTo(1);

        ScheduledTransfer after = reload(s);
        assertThat(after.getStatus()).isEqualTo(ScheduleStatus.COMPLETED);
        assertThat(after.getRunCount()).isEqualTo(1);
        assertThat(after.getLastRunAt()).isNotNull();
        assertThat(after.getLastError()).isNull();
        assertThat(transactionsOf(s)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT scheduled_run_at FROM transactions WHERE scheduled_transfer_id = ?",
                java.sql.Timestamp.class, s.getId()).toInstant()).isEqualTo(runAt);
        // Layer 2: the key is derived from (id, run time) and points at the transaction
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM idempotency_keys
                 WHERE user_id = ? AND idempotency_key = ? AND status = 'COMPLETED' AND transaction_id IS NOT NULL
                """, Integer.class, alice.userId(), "sched:" + s.getId() + ":" + runAt.getEpochSecond())).isEqualTo(1);
        assertThat(balance(alice)).isEqualByComparingTo("700");
        assertThat(balance(bob)).isEqualByComparingTo("300");

        assertThat(runner.runDueBatch(10)).isZero();   // nothing due any more
        assertThat(transactionsOf(s)).isEqualTo(1);
    }

    @Test
    void notEnoughMoneyFailsAOnceScheduleAndRecordsWhy() {
        ScheduledTransfer s = once("5000", Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS));

        runner.runDueBatch(10);

        ScheduledTransfer after = reload(s);
        assertThat(after.getStatus()).isEqualTo(ScheduleStatus.FAILED);
        assertThat(after.getLastError()).startsWith("INSUFFICIENT_FUNDS").doesNotContain("1000");   // never the balance
        assertThat(after.getRunCount()).isZero();
        assertThat(transactionsOf(s)).isZero();
        assertThat(balance(alice)).isEqualByComparingTo("1000");
    }

    @Test
    void onceScheduleFoundTooLateIsMissedNotPaid() {
        // The app was down for longer than once-max-lateness (6 h): paying now would surprise the user.
        Instant runAt = Instant.now().minus(properties.onceMaxLateness()).minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        ScheduledTransfer s = once("300", runAt);

        assertThat(runner.runDueBatch(10)).isEqualTo(1);

        ScheduledTransfer after = reload(s);
        assertThat(after.getStatus()).isEqualTo(ScheduleStatus.FAILED);
        assertThat(after.getLastError()).startsWith("MISSED");
        assertThat(after.getRunCount()).isZero();
        assertThat(transactionsOf(s)).isZero();
        assertThat(balance(alice)).isEqualByComparingTo("1000");
    }

    /**
     * Task 20, F4: quota "count, then insert" under concurrency. The per-user advisory lock makes the
     * creates count one after another: exactly max-active-per-user are created, the rest refused.
     */
    @Test
    void parallelCreatesNeverExceedTheQuota() throws Exception {
        int max = properties.maxActivePerUser();
        Instant runAt = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

        List<String> outcomes = inParallel(max + 5, () -> {
            try {
                scheduledTransferService.create(alice.userId(), new com.mockwallet.transaction.dto.CreateScheduleRequest(
                        bob.phone(), new BigDecimal("10"), null, "ONCE", runAt, null, null, null, "quota", "000000", null), key());
                return "CREATED";
            } catch (com.mockwallet.infrastructure.exception.BusinessException e) {
                return e.getErrorCode().name();
            }
        });

        assertThat(outcomes).filteredOn("CREATED"::equals).hasSize(max);
        assertThat(outcomes).filteredOn("SCHEDULE_LIMIT_REACHED"::equals).hasSize(5);
        assertThat(schedules.countByUserIdAndStatusIn(alice.userId(), List.of(ScheduleStatus.ACTIVE, ScheduleStatus.PAUSED)))
                .isEqualTo(max);
    }

    // ------------------------------------------------------------------ several instances

    @Test
    void twoSchedulerInstancesRunningTogetherNeverPayTwice() throws Exception {
        Instant runAt = Instant.now().minusSeconds(300).truncatedTo(ChronoUnit.SECONDS);
        List<ScheduledTransfer> created = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            created.add(once("10", runAt.plusSeconds(i)));
        }

        List<Integer> claimed = inParallel(2, () -> runner.runDueBatch(6));   // two "instances" poll at once

        assertThat(claimed.stream().mapToInt(Integer::intValue).sum()).isBetween(6, 12);   // disjoint, or overlapping and skipped
        for (ScheduledTransfer s : created) {
            assertThat(transactionsOf(s)).as("transactions of %s", s.getId()).isEqualTo(1);
            assertThat(reload(s).getRunCount()).isEqualTo(1);
            assertThat(reload(s).getStatus()).isEqualTo(ScheduleStatus.COMPLETED);
        }
        assertThat(balance(alice)).isEqualByComparingTo("940");
        assertThat(reconciliationService.reconcile().issues()).isEmpty();
    }

    @Test
    void theSameRunExecutedByTwoInstancesAtOnceMovesMoneyOnce() throws Exception {
        Instant runAt = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);
        ScheduledTransfer s = once("100", runAt);

        List<ScheduledRunExecutor.Outcome> outcomes = inParallel(2, () -> executor.run(s.getId(), runAt));

        assertThat(outcomes).containsExactlyInAnyOrder(ScheduledRunExecutor.Outcome.EXECUTED, ScheduledRunExecutor.Outcome.SKIPPED);
        assertThat(transactionsOf(s)).isEqualTo(1);
        assertThat(balance(alice)).isEqualByComparingTo("900");
    }

    @Test
    void uniqueIndexBlocksASecondTransactionForTheSameRun() {
        Instant runAt = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);
        ScheduledTransfer s = once("100", runAt);
        runner.runDueBatch(10);
        UUID txId = jdbc.queryForObject("SELECT id FROM transactions WHERE scheduled_transfer_id = ?", UUID.class, s.getId());

        // Layer 3 directly: copy the row with the same (scheduled_transfer_id, scheduled_run_at)
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO transactions (type, status, amount, fee_amount, currency, source_wallet_id, destination_wallet_id,
                                          initiated_by, scheduled_transfer_id, scheduled_run_at, completed_at)
                SELECT type, status, amount, fee_amount, currency, source_wallet_id, destination_wallet_id,
                       initiated_by, scheduled_transfer_id, scheduled_run_at, completed_at
                  FROM transactions WHERE id = ?
                """, txId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_tx_sched_run");

        // Layer 3 through the scheduler: the idempotency key is gone (as after 24 h) and the schedule is
        // due again for the SAME run time: the database refuses the second payment.
        jdbc.update("DELETE FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ?",
                alice.userId(), "sched:" + s.getId() + ":" + runAt.getEpochSecond());
        jdbc.update("UPDATE scheduled_transfers SET status = 'ACTIVE' WHERE id = ?", s.getId());

        runner.runDueBatch(10);

        assertThat(transactionsOf(s)).isEqualTo(1);
        assertThat(balance(alice)).isEqualByComparingTo("900");
        assertThat(reload(s).getLastError()).contains("uq_tx_sched_run");
        assertThat(reload(s).getStatus()).isEqualTo(ScheduleStatus.COMPLETED);
    }

    // ------------------------------------------------------------------ RECURRING

    @Test
    void recurringRunsOnceAfterAMisfireAndMovesToTheNextFutureTime() {
        // Hourly; due 5 hours ago (the app was down): ONE run, not five
        Instant missed = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.HOURS);
        ScheduledTransfer s = recurring("0 0 * * * *", "50", missed, 2);

        runner.runDueBatch(10);

        ScheduledTransfer after = reload(s);
        assertThat(after.getRunCount()).isEqualTo(1);
        assertThat(after.getStatus()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(after.getNextRunAt())
                .isEqualTo(ScheduleCalendar.next(ScheduleCalendar.parse("0 0 * * * *"), after.getLastRunAt(), properties.zoneId()))
                .isAfter(Instant.now());
        assertThat(transactionsOf(s)).isEqualTo(1);
        assertThat(runner.runDueBatch(10)).isZero();   // next run is in the future

        // The next hour "arrives": second run reaches max_runs = 2
        jdbc.update("UPDATE scheduled_transfers SET next_run_at = ? WHERE id = ?",
                java.sql.Timestamp.from(missed.plus(1, ChronoUnit.HOURS)), s.getId());
        runner.runDueBatch(10);
        assertThat(reload(s).getRunCount()).isEqualTo(2);
        assertThat(reload(s).getStatus()).isEqualTo(ScheduleStatus.COMPLETED);
        assertThat(transactionsOf(s)).isEqualTo(2);
        assertThat(balance(alice)).isEqualByComparingTo("900");
    }

    @Test
    void recurringFailureSkipsTheOccurrenceAndPausesAfterThreeInARow() {
        Instant due = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS);
        ScheduledTransfer s = recurring("0 0 * * * *", "5000", due, null);   // more than the balance

        for (int i = 1; i <= 3; i++) {
            jdbc.update("UPDATE scheduled_transfers SET next_run_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(due.minus(i, ChronoUnit.HOURS)), s.getId());
            runner.runDueBatch(10);
            ScheduledTransfer after = reload(s);
            assertThat(after.getConsecutiveFailures()).isEqualTo(i);
            assertThat(after.getLastError()).startsWith("INSUFFICIENT_FUNDS");
            assertThat(after.getNextRunAt()).isAfter(Instant.now());
            assertThat(after.getStatus()).isEqualTo(i < 3 ? ScheduleStatus.ACTIVE : ScheduleStatus.PAUSED);
        }
        assertThat(reload(s).getRunCount()).isZero();
        assertThat(transactionsOf(s)).isZero();
    }

    @Test
    void limitsStillApplyToScheduledRuns() {
        jdbc.update("""
                INSERT INTO limit_rules (user_id, transaction_type, limit_type, currency, max_amount, max_count)
                VALUES (?, 'TRANSFER', 'PER_TRANSACTION', 'VND', 100, NULL)
                """, alice.userId());
        ScheduledTransfer s = once("200", Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS));

        runner.runDueBatch(10);

        assertThat(reload(s).getStatus()).isEqualTo(ScheduleStatus.FAILED);
        assertThat(reload(s).getLastError()).startsWith("LIMIT_EXCEEDED").contains("per-transaction");
    }

    @Test
    void runnerRefusesToRunInsideATransaction() {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(txManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(st -> runner.runDueBatch(1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("must not run inside a transaction");
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;

    // ------------------------------------------------------------------ API

    @Test
    void createWithPinThenPauseResumeCancel() throws Exception {
        pinService.setPin(alice.userId(), null, "135790");
        String bearer = "Bearer " + jwtService.issue(alice.userId(), "USER").token();
        String runAt = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();

        // Wrong PIN: no schedule
        mvc.perform(post("/api/v1/scheduled-transfers").header("Authorization", bearer).header("X-Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(onceBody(runAt, "000000")))
                .andExpect(status().isForbidden());
        // Too frequent recurring
        mvc.perform(post("/api/v1/scheduled-transfers").header("Authorization", bearer).header("X-Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"receiverPhone":"%s","amount":"100","scheduleType":"RECURRING","cron":"0 */10 * * * *","pin":"135790"}
                                """.formatted(bob.phone())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        // ONCE in the past
        mvc.perform(post("/api/v1/scheduled-transfers").header("Authorization", bearer).header("X-Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(onceBody("2020-01-01T00:00:00Z", "135790")))
                .andExpect(status().isBadRequest());

        String created = mvc.perform(post("/api/v1/scheduled-transfers").header("Authorization", bearer)
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(onceBody(runAt, "135790")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.receiverPhone").value(bob.phone()))
                .andExpect(jsonPath("$.data.nextRunAt").value(runAt))
                .andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(created, "$.data.id");
        assertThat(created).doesNotContain("135790");   // the PIN is never echoed or stored

        mvc.perform(get("/api/v1/scheduled-transfers").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(id));
        mvc.perform(post("/api/v1/scheduled-transfers/{id}/pause", id).header("Authorization", bearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAUSED"));
        mvc.perform(post("/api/v1/scheduled-transfers/{id}/resume", id).header("Authorization", bearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACTIVE"));
        mvc.perform(post("/api/v1/scheduled-transfers/{id}/cancel", id).header("Authorization", bearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
        mvc.perform(post("/api/v1/scheduled-transfers/{id}/resume", id).header("Authorization", bearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isConflict());

        // Someone else's schedule: 404, never 403 (does not reveal that it exists)
        String bobBearer = "Bearer " + jwtService.issue(bob.userId(), "USER").token();
        mvc.perform(post("/api/v1/scheduled-transfers/{id}/cancel", id).header("Authorization", bobBearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isNotFound());
        // Reserved idempotency prefix on the normal transfer API
        mvc.perform(post("/api/v1/transfers").header("Authorization", bearer).header("X-Idempotency-Key", "sched:" + id + ":1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receiverPhone\":\"%s\",\"amount\":\"1\",\"pin\":\"135790\"}".formatted(bob.phone())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminSeesEverySchedulesOwnerAndCanCancelOneWithAnAuditedReason() throws Exception {
        RegisterResponse admin = register("Admin");
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.userId());
        String adminBearer = "Bearer " + jwtService.issue(admin.userId(), "ADMIN").token();
        ScheduledTransfer s = recurring("0 0 8 * * *", "50", Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS), null);

        mvc.perform(get("/api/v1/admin/scheduled-transfers").param("userId", alice.userId().toString())
                        .header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].ownerPhone").value(alice.phone()))
                .andExpect(jsonPath("$.data.items[0].receiverPhone").value(bob.phone()))
                .andExpect(jsonPath("$.data.items[0].amount").value("50.0000"));
        // Not for users
        mvc.perform(get("/api/v1/admin/scheduled-transfers")
                        .header("Authorization", "Bearer " + jwtService.issue(alice.userId(), "USER").token()))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/admin/scheduled-transfers/{id}/cancel", s.getId()).header("Authorization", adminBearer)
                        .header("X-Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"  Reported as fraud  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(reload(s).getStatus()).isEqualTo(ScheduleStatus.CANCELLED);
        mvc.perform(post("/api/v1/admin/scheduled-transfers/{id}/cancel", s.getId()).header("Authorization", adminBearer)
                        .header("X-Idempotency-Key", key()))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/v1/admin/audit-log").param("targetId", s.getId().toString()).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].action").value("SCHEDULE_CANCEL"))
                .andExpect(jsonPath("$.data.items[0].adminId").value(admin.userId().toString()))
                .andExpect(jsonPath("$.data.items[0].reason").value("Reported as fraud"))
                .andExpect(jsonPath("$.data.items[0].details.from").value("ACTIVE"));
    }

    // ------------------------------------------------------------------ helpers

    private String onceBody(String runAt, String pin) {
        return """
                {"receiverPhone":"%s","amount":"100","scheduleType":"ONCE","runAt":"%s","pin":"%s"}
                """.formatted(bob.phone(), runAt, pin);
    }

    private ScheduledTransfer once(String amount, Instant runAt) {
        return save(ScheduleType.ONCE, null, amount, runAt, null);
    }

    private ScheduledTransfer recurring(String cron, String amount, Instant nextRunAt, Integer maxRuns) {
        return save(ScheduleType.RECURRING, cron, amount, nextRunAt, maxRuns);
    }

    private ScheduledTransfer save(ScheduleType type, String cron, String amount, Instant nextRunAt, Integer maxRuns) {
        return schedules.saveAndFlush(ScheduledTransfer.builder()
                .userId(alice.userId())
                .sourceWalletId(walletOf(alice))
                .destinationWalletId(walletOf(bob))
                .amount(new BigDecimal(amount).setScale(4))
                .currency("VND")
                .scheduleType(type)
                .cronExpression(cron)
                .nextRunAt(nextRunAt)
                .maxRuns(maxRuns)
                .status(ScheduleStatus.ACTIVE)
                .description("rent")
                .build());
    }

    private ScheduledTransfer reload(ScheduledTransfer s) {
        return schedules.findById(s.getId()).orElseThrow();
    }

    private int transactionsOf(ScheduledTransfer s) {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE scheduled_transfer_id = ?", Integer.class, s.getId());
    }

    private <T> List<T> inParallel(int n, java.util.concurrent.Callable<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID walletOf(RegisterResponse u) {
        return jdbc.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, u.userId());
    }

    private BigDecimal balance(RegisterResponse u) {
        return jdbc.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", BigDecimal.class, u.userId());
    }

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
