package com.mockwallet.infrastructure.outbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The scheduled side of the outbox. Safe on several instances at once (SKIP LOCKED everywhere,
 * no ShedLock needed). Disabled in tests, which call the relay and the cleaner directly.
 * A failed run is logged (class name only) and never stops the next one.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxJobs {

    /** Drain up to this many full batches per tick, then let the other jobs have the scheduler. */
    private static final int MAX_BATCHES_PER_RUN = 20;

    private final OutboxRelay relay;
    private final OutboxCleaner cleaner;
    private final OutboxProperties properties;

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "${app.outbox.relay.fixed-delay:PT1S}")
    void relay() {
        try {
            int batches = 0;
            while (relay.relayBatch() == properties.relay().batchSize() && ++batches < MAX_BATCHES_PER_RUN) {
                // full batch: more rows are probably due
            }
        } catch (RuntimeException e) {
            log.warn("Outbox relay run failed: {}", e.getClass().getSimpleName());
        }
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "${app.outbox.recovery.fixed-delay:PT30S}")
    void recoverStuck() {
        try {
            relay.recoverStuck();
        } catch (RuntimeException e) {
            log.warn("Outbox recovery run failed: {}", e.getClass().getSimpleName());
        }
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "${app.outbox.cleanup.fixed-delay:PT1H}")
    void cleanup() {
        try {
            cleaner.purgePublished();
        } catch (RuntimeException e) {
            log.warn("Outbox cleanup run failed: {}", e.getClass().getSimpleName());
        }
    }
}
