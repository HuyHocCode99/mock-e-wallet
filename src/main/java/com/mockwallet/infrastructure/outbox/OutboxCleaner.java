package com.mockwallet.infrastructure.outbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Deletes PUBLISHED rows older than app.outbox.cleanup.retention, batch by batch (each batch its
 * own short transaction, FOR UPDATE SKIP LOCKED: safe on several instances). PENDING, PROCESSING
 * and FAILED rows are never deleted.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxCleaner {

    private final OutboxEventRepository repository;
    private final OutboxProperties properties;

    /** @return how many rows were deleted */
    public int purgePublished() {
        double retentionSeconds = properties.cleanup().retention().toMillis() / 1000.0;
        int batch = properties.cleanup().batchSize();
        int total = 0;
        int deleted;
        do {
            deleted = repository.deletePublishedBatch(retentionSeconds, batch);
            total += deleted;
        } while (deleted == batch);
        if (total > 0) {
            log.info("Outbox cleanup: deleted {} published event(s) older than {}", total, properties.cleanup().retention());
        }
        return total;
    }
}
