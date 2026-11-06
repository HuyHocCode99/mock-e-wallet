package com.mockwallet.infrastructure.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, UUID> {

    /**
     * Atomically claims the key. Returns 1 if this caller inserted the row (first request),
     * 0 if the key already exists. If another transaction holds an uncommitted row with the
     * same key, PostgreSQL waits for it to finish, so two callers can never both get 1.
     * status comes from the column default (IN_PROGRESS); expires_at = now() + ttlSeconds
     * (app.idempotency.ttl). The database clock is used, like the cleanup job's "expires_at < now()".
     */
    @Modifying
    @Query(value = """
            INSERT INTO idempotency_keys (user_id, idempotency_key, request_hash, expires_at)
            VALUES (:userId, :key, :requestHash, now() + make_interval(secs => :ttlSeconds))
            ON CONFLICT (user_id, idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("userId") UUID userId,
                       @Param("key") String key,
                       @Param("requestHash") String requestHash,
                       @Param("ttlSeconds") long ttlSeconds);

    Optional<IdempotencyKey> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    /**
     * IN_PROGRESS -> COMPLETED with the response to replay on retries.
     * Returns 1 on success, 0 if the key is missing or no longer IN_PROGRESS.
     * responseBody is a JSON string, cast to jsonb in SQL. updated_at is set by trigger.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE idempotency_keys
               SET status          = 'COMPLETED',
                   transaction_id  = :transactionId,
                   response_status = :responseStatus,
                   response_body   = CAST(:responseBody AS jsonb)
             WHERE user_id = :userId
               AND idempotency_key = :key
               AND status = 'IN_PROGRESS'
            """, nativeQuery = true)
    int markCompleted(@Param("userId") UUID userId,
                      @Param("key") String key,
                      @Param("transactionId") UUID transactionId,
                      @Param("responseStatus") short responseStatus,
                      @Param("responseBody") String responseBody);

    /**
     * Deletes up to batchSize expired keys in its OWN short transaction (uses idx_idem_expires).
     * SKIP LOCKED: rows already locked by another instance's batch are skipped, not waited on,
     * so several instances can clean concurrently without blocking or double-counting.
     */
    @Transactional
    @Modifying
    @Query(value = """
            DELETE FROM idempotency_keys
             WHERE id IN (SELECT id FROM idempotency_keys
                           WHERE expires_at < now()
                           ORDER BY expires_at
                           LIMIT :batchSize
                           FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    int deleteExpiredBatch(@Param("batchSize") int batchSize);
}
