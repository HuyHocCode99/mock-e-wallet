package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import com.mockwallet.transaction.repository.ScheduledTransferRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Runs due scheduled transfers. Safe with several instances, three independent layers:
 * <ol>
 *   <li>claim with FOR UPDATE SKIP LOCKED (disjoint sets), and each run re-locks its row SKIP LOCKED
 *       and checks it is still due for that run time;</li>
 *   <li>idempotency key "sched:{id}:{epochSecond(runAt)}": a repeated run replays, never re-pays;</li>
 *   <li>unique index uq_tx_sched_run: the database refuses a second transaction for one run.</li>
 * </ol>
 * Not transactional itself: step 1 is a short transaction, then every run gets its own transaction
 * in ScheduledRunExecutor (another bean, so the @Transactional proxy is really used).
 */
@Slf4j
@Component
public class ScheduledTransferRunner {

    record DueRun(UUID scheduleId, Instant runAt) {
    }

    private final ScheduledTransferRepository repository;
    private final ScheduledRunExecutor executor;
    private final ScheduleProperties properties;
    private final TransactionTemplate tx;

    public ScheduledTransferRunner(ScheduledTransferRepository repository, ScheduledRunExecutor executor,
                                   ScheduleProperties properties, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.executor = executor;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** @return how many due schedules were claimed (a full batch means more may be due) */
    public int runDueBatch() {
        return runDueBatch(properties.batchSize());
    }

    public int runDueBatch(int limit) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "ScheduledTransferRunner must not run inside a transaction: each run needs its own");
        // Step 1: short transaction, committed before any money moves
        List<DueRun> due = tx.execute(s -> repository.claimDue(limit).stream()
                .map(d -> new DueRun(d.getId(), d.getRunAt())).toList());
        if (due == null || due.isEmpty()) {
            return 0;
        }
        // Step 2: one transaction per run
        for (DueRun d : due) {
            runOne(d);
        }
        return due.size();
    }

    void runOne(DueRun d) {
        try {
            ScheduledRunExecutor.Outcome outcome = executor.run(d.scheduleId(), d.runAt());
            if (outcome == ScheduledRunExecutor.Outcome.MISSED) {
                log.info("Scheduled transfer {} run {} missed (too late), marked FAILED", d.scheduleId(), d.runAt());
            } else {
                log.debug("Scheduled transfer {} run {}: {}", d.scheduleId(), d.runAt(), outcome);
            }
        } catch (RetryableBusinessException | PessimisticLockingFailureException e) {
            // Busy (lock timeout, pool exhausted): transient. Nothing recorded, still due: next poll retries.
            log.info("Scheduled transfer {} busy, retried at the next poll: {}", d.scheduleId(), e.getClass().getSimpleName());
        } catch (BusinessException e) {
            // Insufficient funds, frozen wallet, limit exceeded, receiver gone...: rolled back; record it.
            log.info("Scheduled transfer {} run {} failed: {}", d.scheduleId(), d.runAt(), e.getErrorCode());
            executor.recordFailure(d.scheduleId(), d.runAt(), ScheduledRunExecutor.describe(e));
        } catch (DataIntegrityViolationException e) {
            if (isDuplicateRun(e)) {
                log.warn("Scheduled transfer {} run {} already executed: blocked by uq_tx_sched_run", d.scheduleId(), d.runAt());
                executor.skipRun(d.scheduleId(), d.runAt(), "Run already executed (blocked by uq_tx_sched_run)");
            } else {
                recordUnexpected(d, e);
            }
        } catch (RuntimeException e) {
            recordUnexpected(d, e);
        }
    }

    private void recordUnexpected(DueRun d, RuntimeException e) {
        log.warn("Scheduled transfer {} run {} failed unexpectedly: {}", d.scheduleId(), d.runAt(), e.getClass().getSimpleName());
        executor.recordFailure(d.scheduleId(), d.runAt(), "INTERNAL_ERROR: " + e.getClass().getSimpleName());
    }

    static boolean isDuplicateRun(DataIntegrityViolationException e) {
        String message = NestedExceptionUtils.getMostSpecificCause(e).getMessage();
        return message != null && message.contains("uq_tx_sched_run");
    }
}
