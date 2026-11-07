package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.dto.ScheduledTransferCommand;
import com.mockwallet.transaction.dto.TransferResult;
import com.mockwallet.transaction.entity.ScheduleType;
import com.mockwallet.transaction.entity.ScheduledTransfer;
import com.mockwallet.transaction.repository.ScheduledTransferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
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
        SKIPPED,
        /** ONCE schedule found later than once-max-lateness (app was down): FAILED, no money moved. */
        MISSED
    }

    /** last_error of a ONCE schedule that was too late to run. */
    static final String MISSED_ERROR = "MISSED: not executed, more than %d minutes after the scheduled time";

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
        // A one-off payment hours late is probably not wanted any more (it may have been paid by
        // hand meanwhile): fail it instead of moving money at a time the user did not choose.
        // Recurring schedules keep the misfire rule (run once, then jump ahead), see nextOccurrence() and ScheduledTransfer.recordSuccess().
        Instant now = clock.instant();
        if (due.getScheduleType() == ScheduleType.ONCE
                && Duration.between(runAt, now).compareTo(properties.onceMaxLateness()) > 0) {
            due.markMissed(String.format(MISSED_ERROR, properties.onceMaxLateness().toMinutes()));
            return Outcome.MISSED;
        }
        // Joins THIS transaction (REQUIRED): the transfer and the bookkeeping below commit together.
        TransferResult result = transferService.transferScheduled(new ScheduledTransferCommand(due.getId(), runAt,
                due.getUserId(), due.getSourceWalletId(), due.getDestinationWalletId(), due.getAmount(),
                due.getCurrency(), due.getDescription()));
        // Re-read the row (still locked by this transaction): the transfer CLEARS the persistence context
        // (idempotency complete() is @Modifying(clearAutomatically = true)), so `due` is detached now and
        // changes made to it would silently never be written.
        ScheduledTransfer s = repository.findById(scheduleId).orElseThrow();
        now = clock.instant();
        s.recordSuccess(now, nextOccurrence(s, runAt, now));
        return result.replayed() ? Outcome.REPLAYED : Outcome.EXECUTED;
    }

    /**
     * ONCE -> FAILED. RECURRING -> skip this occurrence, move to the next; PAUSED after
     * pause-after-failures consecutive failures so a broken order does not fail forever.
     */
    @Transactional
    public void recordFailure(UUID scheduleId, Instant runAt, String error) {
        repository.lockForResult(scheduleId, runAt).ifPresent(s ->
                s.recordFailure(truncate(error), nextOccurrence(s, runAt, clock.instant()), properties.pauseAfterFailures()));
    }

    /** The run is known to be done already (uq_tx_sched_run): move on without counting it again. */
    @Transactional
    public void skipRun(UUID scheduleId, Instant runAt, String note) {
        repository.lockForResult(scheduleId, runAt).ifPresent(s ->
                s.skipRun(truncate(note), nextOccurrence(s, runAt, clock.instant())));
    }

    /**
     * Next occurrence strictly after max(now, runAt): a schedule that was late by many periods ran
     * ONCE (for runAt) and now jumps to the next future time, no catch-up burst. Null for a ONCE
     * schedule. The entity turns a null or a time past end_at into COMPLETED.
     */
    private Instant nextOccurrence(ScheduledTransfer s, Instant runAt, Instant now) {
        if (!s.isRecurring()) {
            return null;
        }
        Instant from = now.isAfter(runAt) ? now : runAt;
        return ScheduleCalendar.next(ScheduleCalendar.parse(s.getCronExpression()), from, properties.zoneId());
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
