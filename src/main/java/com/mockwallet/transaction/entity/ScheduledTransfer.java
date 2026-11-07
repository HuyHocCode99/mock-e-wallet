package com.mockwallet.transaction.entity;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A standing order of the user, authorized once with the PIN at creation.
 * next_run_at is always a whole second: it is part of the run's identity (idempotency key
 * "sched:{id}:{epochSecond}", uq_tx_sched_run) and is compared for equality when fencing.
 * <p>
 * The state machine lives HERE, not in the services: status, next run and run counters have no
 * setter, every change goes through one of the transition methods below, which enforce what is
 * allowed. Services compute the next cron occurrence (ScheduleCalendar) and pass it in.
 * <pre>
 *   ACTIVE --pause--> PAUSED --resume--> ACTIVE        ACTIVE | PAUSED --cancel--> CANCELLED
 *   ACTIVE --run ok / skipped--> ACTIVE (next) | COMPLETED (ONCE, max_runs, no next, past end_at)
 *   ACTIVE --run failed--> FAILED (ONCE) | ACTIVE (next) | PAUSED (N failures in a row)
 * </pre>
 */
@Entity
@Table(name = "scheduled_transfers")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduledTransfer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "source_wallet_id", nullable = false, updatable = false)
    private UUID sourceWalletId;

    @Column(name = "destination_wallet_id", nullable = false, updatable = false)
    private UUID destinationWalletId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "schedule_type", nullable = false, updatable = false, length = 10)
    private ScheduleType scheduleType;

    @Column(name = "cron_expression", updatable = false, length = 100)
    private String cronExpression;

    @Column(name = "next_run_at", nullable = false)
    @Setter(AccessLevel.NONE)
    private Instant nextRunAt;

    @Column(name = "last_run_at")
    @Setter(AccessLevel.NONE)
    private Instant lastRunAt;

    @Column(name = "end_at", updatable = false)
    private Instant endAt;

    @Column(name = "run_count", nullable = false)
    @Setter(AccessLevel.NONE)
    private int runCount;

    @Column(name = "max_runs", updatable = false)
    private Integer maxRuns;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Setter(AccessLevel.NONE)
    private ScheduleStatus status;

    @Column(name = "last_error", length = 500)
    @Setter(AccessLevel.NONE)
    private String lastError;

    @Column(name = "consecutive_failures", nullable = false)
    @Setter(AccessLevel.NONE)
    private int consecutiveFailures;

    @Column(name = "description", updatable = false, length = 255)
    private String description;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    // ---------------------------------------------------------------- state machine

    public boolean isRecurring() {
        return scheduleType == ScheduleType.RECURRING;
    }

    /** By the owner. */
    public void pause() {
        requireStatus("Only an ACTIVE schedule can be paused", ScheduleStatus.ACTIVE);
        status = ScheduleStatus.PAUSED;
    }

    /** By the owner or an admin. */
    public void cancel() {
        requireStatus("Only an ACTIVE or PAUSED schedule can be cancelled", ScheduleStatus.ACTIVE, ScheduleStatus.PAUSED);
        status = ScheduleStatus.CANCELLED;
    }

    /**
     * By the owner. RECURRING restarts at {@code nextOccurrence}, the first FUTURE cron time (no
     * catch-up of what was missed while paused); ONCE keeps its time and ignores it.
     */
    public void resume(Instant nextOccurrence) {
        requireStatus("Only a PAUSED schedule can be resumed", ScheduleStatus.PAUSED);
        consecutiveFailures = 0;
        status = ScheduleStatus.ACTIVE;
        if (isRecurring()) {
            moveTo(nextOccurrence);
        }
    }

    /** A run moved the money at {@code at}. ONCE or max_runs reached: COMPLETED, else on to the next occurrence. */
    public void recordSuccess(Instant at, Instant nextOccurrence) {
        runCount++;
        lastRunAt = at;
        lastError = null;
        consecutiveFailures = 0;
        if (!isRecurring() || (maxRuns != null && runCount >= maxRuns)) {
            status = ScheduleStatus.COMPLETED;
        } else {
            moveTo(nextOccurrence);
        }
    }

    /** A run failed. ONCE: FAILED. RECURRING: skip to the next occurrence, PAUSED after N failures in a row. */
    public void recordFailure(String error, Instant nextOccurrence, int pauseAfterFailures) {
        lastError = error;
        if (!isRecurring()) {
            status = ScheduleStatus.FAILED;
            return;
        }
        consecutiveFailures++;
        moveTo(nextOccurrence);
        if (status == ScheduleStatus.ACTIVE && consecutiveFailures >= pauseAfterFailures) {
            status = ScheduleStatus.PAUSED;
        }
    }

    /** A ONCE schedule found too late (the app was down): FAILED without moving money. */
    public void markMissed(String error) {
        status = ScheduleStatus.FAILED;
        lastError = error;
    }

    /** This run is known to be done already (uq_tx_sched_run): move on without counting it again. */
    public void skipRun(String note, Instant nextOccurrence) {
        lastError = note;
        if (isRecurring()) {
            moveTo(nextOccurrence);
        } else {
            status = ScheduleStatus.COMPLETED;
        }
    }

    /** Next run, or COMPLETED when the cron never fires again (null) or the next time is past end_at. */
    private void moveTo(Instant next) {
        if (next == null || (endAt != null && next.isAfter(endAt))) {
            status = ScheduleStatus.COMPLETED;
            return;
        }
        nextRunAt = next;
    }

    private void requireStatus(String detail, ScheduleStatus... allowed) {
        for (ScheduleStatus a : allowed) {
            if (status == a) {
                return;
            }
        }
        throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, detail);
    }
}
