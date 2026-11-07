package com.mockwallet.auth.service;

import com.mockwallet.auth.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes refresh tokens expired for more than a day (a token is created on every refresh, about
 * every 15 minutes per active user). Batches of 1000, one short transaction each, SKIP LOCKED.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.auth.refresh-token.cleanup-enabled", havingValue = "true", matchIfMissing = true)
class RefreshTokenCleanupJob {

    private static final int BATCH = 1000;
    private static final int MAX_BATCHES = 100;

    private final RefreshTokenRepository repository;

    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT1H")
    void run() {
        try {
            int total = 0;
            for (int i = 0; i < MAX_BATCHES; i++) {
                int deleted = repository.deleteExpiredBatch(BATCH);
                total += deleted;
                if (deleted < BATCH) {
                    break;
                }
            }
            if (total > 0) {
                log.info("Deleted {} expired refresh token(s)", total);
            }
        } catch (RuntimeException e) {
            log.warn("Refresh token cleanup failed: {}", e.getClass().getSimpleName());
        }
    }
}
