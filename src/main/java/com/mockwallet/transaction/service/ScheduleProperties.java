package com.mockwallet.transaction.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.time.ZoneId;

@ConfigurationProperties(prefix = "app.schedule")
public record ScheduleProperties(boolean enabled, Duration fixedDelay, int batchSize, Duration minInterval,
                                 int pauseAfterFailures, int maxActivePerUser, String zone,
                                 Duration onceMaxLateness) {

    public ScheduleProperties {
        if (batchSize < 1 || minInterval == null || minInterval.isNegative() || pauseAfterFailures < 1
                || maxActivePerUser < 1 || zone == null
                || onceMaxLateness == null || onceMaxLateness.compareTo(Duration.ofMinutes(1)) < 0) {
            throw new IllegalStateException("Invalid app.schedule.* configuration");
        }
        ZoneId.of(zone);   // fail fast on a typo
    }

    public ZoneId zoneId() {
        return ZoneId.of(zone);
    }
}
