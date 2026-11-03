package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.mockwallet.transaction.entity.ScheduledTransfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ScheduleView(UUID id, String scheduleType, String status, String receiverPhone,
                           @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String currency,
                           String cron, Instant nextRunAt, Instant lastRunAt, Instant endAt, int runCount,
                           Integer maxRuns, int consecutiveFailures, String lastError, String description,
                           Instant createdAt) {

    public static ScheduleView of(ScheduledTransfer s, String receiverPhone) {
        return new ScheduleView(s.getId(), s.getScheduleType().name(), s.getStatus().name(), receiverPhone,
                s.getAmount(), s.getCurrency(), s.getCronExpression(), s.getNextRunAt(), s.getLastRunAt(),
                s.getEndAt(), s.getRunCount(), s.getMaxRuns(), s.getConsecutiveFailures(), s.getLastError(),
                s.getDescription(), s.getCreatedAt());
    }
}
