package com.mockwallet.transaction.entity;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The state machines that live in the entities (no Spring, no database): every allowed transition,
 * and every forbidden one rejected by the entity itself, whichever service calls it.
 */
class EntityStateMachineTest {

    private static final Instant T0 = Instant.parse("2026-11-07T01:00:00Z");
    private static final Instant NEXT = Instant.parse("2026-11-08T01:00:00Z");

    private static ScheduledTransfer schedule(ScheduleType type, ScheduleStatus status) {
        return ScheduledTransfer.builder()
                .scheduleType(type)
                .cronExpression(type == ScheduleType.RECURRING ? "0 0 8 * * *" : null)
                .status(status)
                .nextRunAt(T0)
                .amount(BigDecimal.TEN)
                .build();
    }

    private static void assertRejected(Runnable transition) {
        assertThatThrownBy(transition::run).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void pauseAndCancelFollowTheAllowedTransitions() {
        ScheduledTransfer s = schedule(ScheduleType.RECURRING, ScheduleStatus.ACTIVE);
        s.pause();
        assertThat(s.getStatus()).isEqualTo(ScheduleStatus.PAUSED);
        assertRejected(s::pause);                       // PAUSED -> PAUSED
        s.cancel();                                     // PAUSED -> CANCELLED
        assertThat(s.getStatus()).isEqualTo(ScheduleStatus.CANCELLED);
        assertRejected(s::cancel);                      // final
        assertRejected(() -> s.resume(NEXT));           // final

        ScheduledTransfer done = schedule(ScheduleType.ONCE, ScheduleStatus.COMPLETED);
        assertRejected(done::cancel);
        assertRejected(done::pause);
    }

    @Test
    void resumeRestartsARecurringScheduleAtTheNextOccurrenceOrCompletesIt() {
        ScheduledTransfer s = ScheduledTransfer.builder().scheduleType(ScheduleType.RECURRING).cronExpression("0 0 8 * * *")
                .status(ScheduleStatus.PAUSED).nextRunAt(T0).consecutiveFailures(2).build();   // no setter: builder only
        s.resume(NEXT);
        assertThat(s.getStatus()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(s.getNextRunAt()).isEqualTo(NEXT);
        assertThat(s.getConsecutiveFailures()).isZero();

        ScheduledTransfer ended = schedule(ScheduleType.RECURRING, ScheduleStatus.PAUSED);
        ended.setEndAt(T0.plusSeconds(60));
        ended.resume(NEXT);                             // next run is past end_at
        assertThat(ended.getStatus()).isEqualTo(ScheduleStatus.COMPLETED);

        ScheduledTransfer once = schedule(ScheduleType.ONCE, ScheduleStatus.PAUSED);
        once.resume(null);                              // ONCE keeps its own time
        assertThat(once.getStatus()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(once.getNextRunAt()).isEqualTo(T0);
    }

    @Test
    void aSuccessfulRunCompletesOnceAndMaxRunsSchedulesAndAdvancesTheOthers() {
        ScheduledTransfer once = schedule(ScheduleType.ONCE, ScheduleStatus.ACTIVE);
        once.recordSuccess(T0, null);
        assertThat(once.getStatus()).isEqualTo(ScheduleStatus.COMPLETED);
        assertThat(once.getRunCount()).isEqualTo(1);
        assertThat(once.getLastRunAt()).isEqualTo(T0);

        ScheduledTransfer recurring = schedule(ScheduleType.RECURRING, ScheduleStatus.ACTIVE);
        recurring.setMaxRuns(2);
        recurring.recordSuccess(T0, NEXT);
        assertThat(recurring.getStatus()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(recurring.getNextRunAt()).isEqualTo(NEXT);
        recurring.recordSuccess(NEXT, NEXT.plusSeconds(86_400));
        assertThat(recurring.getStatus()).isEqualTo(ScheduleStatus.COMPLETED);   // max_runs reached

        ScheduledTransfer cronEnds = schedule(ScheduleType.RECURRING, ScheduleStatus.ACTIVE);
        cronEnds.recordSuccess(T0, null);                                       // cron never fires again
        assertThat(cronEnds.getStatus()).isEqualTo(ScheduleStatus.COMPLETED);
    }

    @Test
    void failuresFailAOnceScheduleAndPauseARecurringOneAfterNInARow() {
        ScheduledTransfer once = schedule(ScheduleType.ONCE, ScheduleStatus.ACTIVE);
        once.recordFailure("INSUFFICIENT_FUNDS: Insufficient funds", null, 3);
        assertThat(once.getStatus()).isEqualTo(ScheduleStatus.FAILED);
        assertThat(once.getLastError()).startsWith("INSUFFICIENT_FUNDS");

        ScheduledTransfer recurring = schedule(ScheduleType.RECURRING, ScheduleStatus.ACTIVE);
        recurring.recordFailure("e1", NEXT, 3);
        recurring.recordFailure("e2", NEXT.plusSeconds(86_400), 3);
        assertThat(recurring.getStatus()).isEqualTo(ScheduleStatus.ACTIVE);
        recurring.recordFailure("e3", NEXT.plusSeconds(2 * 86_400), 3);
        assertThat(recurring.getStatus()).isEqualTo(ScheduleStatus.PAUSED);
        assertThat(recurring.getConsecutiveFailures()).isEqualTo(3);

        recurring.resume(NEXT.plusSeconds(3 * 86_400));
        recurring.recordSuccess(NEXT.plusSeconds(3 * 86_400), NEXT.plusSeconds(4 * 86_400));
        assertThat(recurring.getConsecutiveFailures()).isZero();
        assertThat(recurring.getLastError()).isNull();
    }

    @Test
    void aMissedOrSkippedRunMovesNoCounter() {
        ScheduledTransfer missed = schedule(ScheduleType.ONCE, ScheduleStatus.ACTIVE);
        missed.markMissed("MISSED");
        assertThat(missed.getStatus()).isEqualTo(ScheduleStatus.FAILED);
        assertThat(missed.getRunCount()).isZero();

        ScheduledTransfer skipped = schedule(ScheduleType.RECURRING, ScheduleStatus.ACTIVE);
        skipped.skipRun("already done", NEXT);
        assertThat(skipped.getStatus()).isEqualTo(ScheduleStatus.ACTIVE);
        assertThat(skipped.getNextRunAt()).isEqualTo(NEXT);
        assertThat(skipped.getRunCount()).isZero();
    }

    @Test
    void aTransactionIsReversedOnlyOnceAndOnlyFromCompleted() {
        Transaction tx = Transaction.builder().status(TransactionStatus.COMPLETED).build();
        tx.markReversed();
        assertThat(tx.getStatus()).isEqualTo(TransactionStatus.REVERSED);
        assertThatThrownBy(tx::markReversed).isInstanceOf(IllegalStateException.class);

        Transaction pending = Transaction.builder().status(TransactionStatus.PENDING).build();
        assertThatThrownBy(pending::markReversed).isInstanceOf(IllegalStateException.class);
    }
}
