package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.mockwallet.transaction.entity.ScheduledTransfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Admin view of a scheduled transfer: the owner is included (the user's own view does not need it). */
public record AdminScheduleView(UUID id, UUID userId, String ownerPhone, String scheduleType, String status,
                                String receiverPhone, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
                                String currency, String cron, Instant nextRunAt, Instant lastRunAt, Instant endAt,
                                int runCount, Integer maxRuns, int consecutiveFailures, String lastError,
                                Instant createdAt) {

    public static AdminScheduleView of(ScheduledTransfer s, String ownerPhone, String receiverPhone) {
        return new AdminScheduleView(s.getId(), s.getUserId(), ownerPhone, s.getScheduleType().name(),
                s.getStatus().name(), receiverPhone, s.getAmount(), s.getCurrency(), s.getCronExpression(),
                s.getNextRunAt(), s.getLastRunAt(), s.getEndAt(), s.getRunCount(), s.getMaxRuns(),
                s.getConsecutiveFailures(), s.getLastError(), s.getCreatedAt());
    }
}
