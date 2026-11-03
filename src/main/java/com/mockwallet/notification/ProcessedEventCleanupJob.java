package com.mockwallet.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Deletes old dedup markers. Retention (30 days) is far longer than any redelivery window
 * (broker redelivery: seconds; outbox republish: until PUBLISHED, outbox rows kept 7 days).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.notification.cleanup.enabled", havingValue = "true", matchIfMissing = true)
class ProcessedEventCleanupJob {

    private static final int BATCH_SIZE = 1000;

    private final ProcessedEventStore store;
    private final Duration retention;

    ProcessedEventCleanupJob(ProcessedEventStore store,
                             @Value("${app.notification.processed-retention:P30D}") Duration retention) {
        this.store = store;
        this.retention = retention;
    }

    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT1H")
    void run() {
        try {
            int total = 0;
            int deleted;
            do {
                deleted = store.deleteOlderThan(retention, BATCH_SIZE);
                total += deleted;
            } while (deleted == BATCH_SIZE);
            if (total > 0) {
                log.info("Notification dedup cleanup: deleted {} marker(s) older than {}", total, retention);
            }
        } catch (RuntimeException e) {
            log.warn("Notification dedup cleanup failed: {}", e.getClass().getSimpleName());
        }
    }
}
