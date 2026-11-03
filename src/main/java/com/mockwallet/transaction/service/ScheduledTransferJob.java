package com.mockwallet.transaction.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls due scheduled transfers. Disabled in tests, which call the runner directly. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.schedule.enabled", havingValue = "true", matchIfMissing = true)
class ScheduledTransferJob {

    private static final int MAX_BATCHES_PER_RUN = 10;

    private final ScheduledTransferRunner runner;
    private final ScheduleProperties properties;

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "${app.schedule.fixed-delay:PT15S}")
    void run() {
        try {
            int batches = 0;
            while (runner.runDueBatch() == properties.batchSize() && ++batches < MAX_BATCHES_PER_RUN) {
                // full batch: more schedules are probably due
            }
        } catch (RuntimeException e) {
            log.warn("Scheduled transfer run failed: {}", e.getClass().getSimpleName());
        }
    }
}
