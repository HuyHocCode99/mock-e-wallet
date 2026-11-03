package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronExpression;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScheduleCalendarTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void nextRunIsEvaluatedInVietnamTime() {
        CronExpression daily8 = ScheduleCalendar.parse("0 0 8 * * *");
        // 09:00 in Vietnam (02:00Z): today's 08:00 is past -> tomorrow 08:00 VN = 01:00Z
        assertThat(ScheduleCalendar.next(daily8, Instant.parse("2026-11-03T02:00:00Z"), VN))
                .isEqualTo(Instant.parse("2026-11-04T01:00:00Z"));
        // Strictly after: exactly at 08:00 VN gives the NEXT day
        assertThat(ScheduleCalendar.next(daily8, Instant.parse("2026-11-04T01:00:00Z"), VN))
                .isEqualTo(Instant.parse("2026-11-05T01:00:00Z"));
    }

    @Test
    void misfireJumpsToTheNextFutureOccurrence() {
        CronExpression hourly = ScheduleCalendar.parse("0 0 * * * *");
        Instant missedRun = Instant.parse("2026-11-03T05:00:00Z");
        Instant now = Instant.parse("2026-11-03T10:17:42Z");   // 5 occurrences were missed
        assertThat(ScheduleCalendar.next(hourly, now.isAfter(missedRun) ? now : missedRun, VN))
                .isEqualTo(Instant.parse("2026-11-03T11:00:00Z"));
    }

    @Test
    void tooFrequentSchedulesAreRejected() {
        Instant now = Instant.parse("2026-11-03T00:00:00Z");
        Duration hour = Duration.ofHours(1);
        assertThatThrownBy(() -> ScheduleCalendar.requireMinInterval(ScheduleCalendar.parse("0 */5 * * * *"), now, VN, hour))
                .isInstanceOf(BusinessException.class).hasMessageContaining("60 minutes");
        // Hourly on average but two runs a minute apart once a day: still rejected
        assertThatThrownBy(() -> ScheduleCalendar.requireMinInterval(ScheduleCalendar.parse("0 0,1 9 * * *"), now, VN, hour))
                .isInstanceOf(BusinessException.class);
        ScheduleCalendar.requireMinInterval(ScheduleCalendar.parse("0 0 * * * *"), now, VN, hour);       // exactly 1h: ok
        ScheduleCalendar.requireMinInterval(ScheduleCalendar.parse("0 30 8 1 * *"), now, VN, hour);      // monthly: ok
    }

    @Test
    void invalidOrNeverFiringExpressions() {
        assertThatThrownBy(() -> ScheduleCalendar.parse("every day")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ScheduleCalendar.parse("0 0 8 * *")).isInstanceOf(BusinessException.class);   // 5 fields (Unix style)
        assertThatThrownBy(() -> ScheduleCalendar.requireMinInterval(ScheduleCalendar.parse("0 0 0 30 2 *"),
                Instant.parse("2026-11-03T00:00:00Z"), VN, Duration.ofHours(1)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("never fires");
    }
}
