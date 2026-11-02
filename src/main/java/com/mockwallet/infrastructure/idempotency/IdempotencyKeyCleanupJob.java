package com.mockwallet.infrastructure.idempotency;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Schedules {@link IdempotencyKeyCleaner}. Safe on several instances at once thanks to
 * FOR UPDATE SKIP LOCKED (no ShedLock needed for this job). Disabled in tests, which call
 * the cleaner directly.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.idempotency.cleanup.enabled", havingValue = "true", matchIfMissing = true)
class IdempotencyKeyCleanupJob {

    private final IdempotencyKeyCleaner cleaner;

    @Scheduled(initialDelayString = "${app.idempotency.cleanup.initial-delay:PT1M}",
               fixedDelayString = "${app.idempotency.cleanup.fixed-delay:PT10M}")
    void run() {
        try {
            cleaner.purgeExpired();
        } catch (RuntimeException e) {
            // Never let one failed run (e.g. DB restart) stop future runs; no request data is logged.
            log.warn("Idempotency cleanup failed: {}", e.getClass().getSimpleName());
        }
    }
}
