package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.dto.ScheduledTransferCommand;
import com.mockwallet.transaction.dto.TransferResult;
import com.mockwallet.transaction.entity.ScheduleStatus;
import com.mockwallet.transaction.entity.ScheduleType;
import com.mockwallet.transaction.entity.ScheduledTransfer;
import com.mockwallet.transaction.repository.ScheduledTransferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * One run = one transaction. A SEPARATE bean from ScheduledTransferRunner on purpose: @Transactional
 * works through the Spring proxy, and a call from inside the same bean (this.run(...)) bypasses
 * the proxy, so no transaction would be started.
 *
 * Success is recorded IN the run's transaction (money moved <=> run counted, atomically). A failure
 * rolls the run back, so it is recorded afterwards in its own transaction (recordFailure).
 * Every write is fenced on (status ACTIVE, next_run_at = the run time): a run already handled by
 * another instance, paused or cancelled meanwhile, is left alone.
 */
@Component
@RequiredArgsConstructor
public class ScheduledRunExecutor {

    /** Business errors whose detail is safe and useful for the user (never a balance). */
    private static final Set<ErrorCode> DETAILED = EnumSet.of(ErrorCode.LIMIT_EXCEEDED, ErrorCode.INVALID_TRANSFER);
    private static final int MAX_ERROR_LENGTH = 500;   // scheduled_transfers.last_error

    public enum Outcome {
        /** The money moved now. */
        EXECUTED,
        /** This run had already happened (idempotency replay); only the bookkeeping was done. */
        REPLAYED,
        /** Not due any more or being run by another instance: nothing done. */
        SKIPPED
    }

    private final ScheduledTransferRepository repository;
    private final TransferService transferService;
    private final ScheduleProperties properties;
    private final Clock clock;

    @Transactional(rollbackFor = Exception.class)
    public Outcome run(UUID scheduleId, Instant runAt) {
        Optional<ScheduledTransfer> locked = repository.lockIfStillDue(scheduleId, runAt);   // held until commit
        if (locked.isEmpty()) {
            return Outcome.SKIPPED;
        }
        ScheduledTransfer due = locked.get();
        // Joins THIS transaction (REQUIRED): the transfer and the bookkeeping below commit together.
        TransferResult result = transferService.transferScheduled(new ScheduledTransferCommand(due.getId(), runAt,
                due.getUserId(), due.getSourceWalletId(), due.getDestinationWalletId(), due.getAmount(),
                due.getCurrency(), due.getDescription()));
        // Re-read the row (still locked by this transaction): the transfer CLEARS the persistence context
        // (idempotency complete() is @Modifying(clearAutomatically = true)), so `due` is detached now and
        // changes made to it would silently never be written.
        ScheduledTransfer s = repository.findById(scheduleId).orElseThrow();
        Instant now = clock.instant();
        s.setRunCount(s.getRunCount() + 1);
        s.setLastRunAt(now);
        s.setLastError(null);
        s.setConsecutiveFailures(0);
        if (s.getScheduleType() == ScheduleType.ONCE
                || (s.getMaxRuns() != null && s.getRunCount() >= s.getMaxRuns())) {
            s.setStatus(ScheduleStatus.COMPLETED);
        } else {
            advance(s, runAt, now);
        }
        return result.replayed() ? Outcome.REPLAYED : Outcome.EXECUTED;
    }

    /**
     * ONCE -> FAILED. RECURRING -> skip this occurrence, move to the next; PAUSED after
     * pause-after-failures consecutive failures so a broken order does not fail forever.
     */
    @Transactional
    public void recordFailure(UUID scheduleId, Instant runAt, String error) {
        repository.lockForResult(scheduleId, runAt).ifPresent(s -> {
            s.setLastError(truncate(error));
            if (s.getScheduleType() == ScheduleType.ONCE) {
                s.setStatus(ScheduleStatus.FAILED);
                return;
            }
            s.setConsecutiveFailures(s.getConsecutiveFailures() + 1);
            advance(s, runAt, clock.instant());
            if (s.getStatus() == ScheduleStatus.ACTIVE && s.getConsecutiveFailures() >= properties.pauseAfterFailures()) {
                s.setStatus(ScheduleStatus.PAUSED);
            }
        });
    }

    /** The run is known to be done already (uq_tx_sched_run): move on without counting it again. */
    @Transactional
    public void skipRun(UUID scheduleId, Instant runAt, String note) {
        repository.lockForResult(scheduleId, runAt).ifPresent(s -> {
            s.setLastError(truncate(note));
            if (s.getScheduleType() == ScheduleType.ONCE) {
                s.setStatus(ScheduleStatus.COMPLETED);
            } else {
                advance(s, runAt, clock.instant());
            }
        });
    }

    /**
     * Next occurrence strictly after max(now, runAt): a schedule that was late by many periods ran
     * ONCE (for runAt) and now jumps to the next future time, no catch-up burst. COMPLETED when the
     * cron never fires again or the next time is past end_at.
     */
    private void advance(ScheduledTransfer s, Instant runAt, Instant now) {
        Instant from = now.isAfter(runAt) ? now : runAt;
        Instant next = ScheduleCalendar.next(ScheduleCalendar.parse(s.getCronExpression()), from, properties.zoneId());
        if (next == null || (s.getEndAt() != null && next.isAfter(s.getEndAt()))) {
            s.setStatus(ScheduleStatus.COMPLETED);
            return;
        }
        s.setNextRunAt(next);
    }

    /** "CODE: message" for last_error. Only safe details are kept (an insufficient-funds detail has the balance). */
    static String describe(BusinessException e) {
        ErrorCode code = e.getErrorCode();
        return code.name() + ": " + (DETAILED.contains(code) ? e.getMessage() : code.getDefaultMessage());
    }

    private static String truncate(String s) {
        return s == null || s.length() <= MAX_ERROR_LENGTH ? s : s.substring(0, MAX_ERROR_LENGTH);
    }
}
