package com.mockwallet.infrastructure.idempotency;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Deletes expired idempotency keys batch by batch; each batch is its own transaction, so
 * row locks last milliseconds. NOT @Transactional itself (that would make one huge transaction).
 * Only keys past expires_at are removed: deleting earlier would let a late client retry be
 * processed again (double charge).
 */
@Slf4j
@Component
public class IdempotencyKeyCleaner {

    private final IdempotencyKeyRepository repository;
    private final int batchSize;

    public IdempotencyKeyCleaner(IdempotencyKeyRepository repository,
                                 @Value("${app.idempotency.cleanup.batch-size:1000}") int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalStateException("app.idempotency.cleanup.batch-size must be > 0");
        }
        this.repository = repository;
        this.batchSize = batchSize;
    }

    /** @return how many keys were deleted in total */
    public int purgeExpired() {
        return purgeExpired(batchSize);
    }

    int purgeExpired(int batch) {
        long start = System.nanoTime();
        int total = 0;
        int batches = 0;
        int deleted;
        do {
            deleted = repository.deleteExpiredBatch(batch);
            total += deleted;
            batches++;
        } while (deleted == batch); // a short batch means nothing (unlocked) is left
        if (total > 0) {
            // Counts only: never log keys or response bodies.
            log.info("Idempotency cleanup: deleted {} expired keys in {} batch(es), {} ms",
                    total, batches, (System.nanoTime() - start) / 1_000_000);
        }
        return total;
    }
}
