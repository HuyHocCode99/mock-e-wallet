package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import org.springframework.scheduling.support.CronExpression;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Pure cron arithmetic (no Spring beans, no database, the caller passes "now").
 * Format: Spring's 6 fields "second minute hour day-of-month month day-of-week", e.g.
 * "0 0 8 * * MON-FRI" = 08:00 on weekdays, evaluated in the configured zone (Asia/Ho_Chi_Minh).
 */
public final class ScheduleCalendar {

    static final int MAX_CRON_LENGTH = 100;            // scheduled_transfers.cron_expression
    static final int INTERVAL_SAMPLES = 10;            // occurrences checked for the minimum interval

    private ScheduleCalendar() {
    }

    public static CronExpression parse(String cron) {
        if (cron == null || cron.isBlank() || cron.length() > MAX_CRON_LENGTH) {
            throw invalid("cron is required for RECURRING (at most " + MAX_CRON_LENGTH + " characters)");
        }
        try {
            return CronExpression.parse(cron.trim());
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid cron expression (6 fields: second minute hour day month weekday)");
        }
    }

    /**
     * First occurrence STRICTLY after {@code after}, as a whole second; null if the expression never
     * fires again (e.g. "0 0 0 30 2 *"). Used after every run with after = max(now, run time): a
     * schedule that missed several occurrences jumps to the next FUTURE one (no catch-up burst).
     */
    public static Instant next(CronExpression cron, Instant after, ZoneId zone) {
        ZonedDateTime next = cron.next(after.atZone(zone));
        return next == null ? null : next.toInstant().truncatedTo(ChronoUnit.SECONDS);
    }

    /** Rejects schedules firing more often than {@code minInterval} anywhere in their next 10 occurrences. */
    public static void requireMinInterval(CronExpression cron, Instant from, ZoneId zone, Duration minInterval) {
        Instant previous = next(cron, from, zone);
        if (previous == null) {
            throw invalid("This cron expression never fires");
        }
        for (int i = 1; i < INTERVAL_SAMPLES; i++) {
            Instant following = next(cron, previous, zone);
            if (following == null) {
                return;
            }
            if (Duration.between(previous, following).compareTo(minInterval) < 0) {
                throw invalid("The schedule may not run more often than every " + minInterval.toMinutes() + " minutes");
            }
            previous = following;
        }
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, detail);
    }
}
