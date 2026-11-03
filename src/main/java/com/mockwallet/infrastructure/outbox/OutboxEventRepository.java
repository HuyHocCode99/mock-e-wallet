package com.mockwallet.infrastructure.outbox;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * The relay works with set-based native statements: every state change is one short UPDATE
 * guarded by the expected current state, never "load entity, change, save".
 */
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /** Columns returned by {@link #claimBatch}. Quoted aliases: PostgreSQL lower-cases unquoted ones. */
    interface ClaimedRow {
        UUID getId();

        String getRoutingKey();

        String getEventType();

        UUID getAggregateId();

        UUID getWebhookEndpointId();

        String getPayload();

        int getAttempts();
    }

    /**
     * Claims up to {@code batchSize} due PENDING rows by switching them to PROCESSING, atomically.
     * FOR UPDATE SKIP LOCKED: rows another instance is claiming right now are skipped instead of
     * waited for, so N relays run in parallel on disjoint rows (no duplicates, no blocking).
     * Uses idx_outbox_poll (next_attempt_at WHERE status = 'PENDING'). The trigger sets updated_at,
     * which recovery reads as the claim time.
     */
    @Transactional
    @Query(value = """
            UPDATE outbox_events
               SET status = 'PROCESSING'
             WHERE id IN (SELECT id
                            FROM outbox_events
                           WHERE status = 'PENDING'
                             AND destination = :destination
                             AND next_attempt_at <= now()
                           ORDER BY next_attempt_at
                           LIMIT :batchSize
                             FOR UPDATE SKIP LOCKED)
            RETURNING id,
                      routing_key   AS "routingKey",
                      event_type    AS "eventType",
                      aggregate_id  AS "aggregateId",
                      webhook_endpoint_id AS "webhookEndpointId",
                      payload::text AS "payload",
                      attempts
            """, nativeQuery = true)
    List<ClaimedRow> claimBatch(@Param("destination") String destination, @Param("batchSize") int batchSize);

    /** @return 0 if the claim was taken away meanwhile (recovered as stuck): nothing is overwritten. */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE outbox_events
               SET status       = 'PUBLISHED',
                   published_at = now(),
                   last_error   = NULL
             WHERE id = :id
               AND status = 'PROCESSING'
               AND attempts = :attempts
            """, nativeQuery = true)
    int markPublished(@Param("id") UUID id, @Param("attempts") int attempts);

    /** One more failed attempt: back to PENDING after the delay, or FAILED once maxAttempts is reached. */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE outbox_events
               SET attempts        = attempts + 1,
                   status          = CASE WHEN attempts + 1 >= :maxAttempts THEN 'FAILED' ELSE 'PENDING' END,
                   next_attempt_at = now() + make_interval(secs => :delaySeconds),
                   last_error      = :error
             WHERE id = :id
               AND status = 'PROCESSING'
               AND attempts = :attempts
            """, nativeQuery = true)
    int markFailed(@Param("id") UUID id, @Param("attempts") int attempts, @Param("maxAttempts") int maxAttempts,
                   @Param("delaySeconds") double delaySeconds, @Param("error") String error);

    /**
     * Rows still PROCESSING long after their claim belong to an instance that died (or hung) between
     * claim and result. They go back to PENDING (counted as an attempt, so a row that crashes the
     * relay every time still ends FAILED). Uses idx_outbox_processing (V2).
     */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE outbox_events
               SET attempts        = attempts + 1,
                   status          = CASE WHEN attempts + 1 >= :maxAttempts THEN 'FAILED' ELSE 'PENDING' END,
                   next_attempt_at = now(),
                   last_error      = 'Stuck in PROCESSING past the timeout (publishing instance stopped?)'
             WHERE status = 'PROCESSING'
               AND updated_at < now() - make_interval(secs => :timeoutSeconds)
            """, nativeQuery = true)
    int recoverStuck(@Param("timeoutSeconds") double timeoutSeconds, @Param("maxAttempts") int maxAttempts);

    /** One cleanup batch: oldest PUBLISHED rows first, via idx_outbox_created. FAILED rows are kept. */
    @Transactional
    @Modifying
    @Query(value = """
            DELETE FROM outbox_events
             WHERE id IN (SELECT id
                            FROM outbox_events
                           WHERE created_at < now() - make_interval(secs => :retentionSeconds)
                             AND status = 'PUBLISHED'
                           ORDER BY created_at
                           LIMIT :batchSize
                             FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    int deletePublishedBatch(@Param("retentionSeconds") double retentionSeconds, @Param("batchSize") int batchSize);

    List<OutboxEvent> findByAggregateId(UUID aggregateId);

    /** Deliveries of a webhook endpoint that is being deleted (idx_outbox_webhook). */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM outbox_events WHERE webhook_endpoint_id = :endpointId", nativeQuery = true)
    int deleteByWebhookEndpoint(@Param("endpointId") UUID endpointId);

    // ------------------------------------------------------------------ admin

    Page<OutboxEvent> findByStatus(OutboxStatus status, Pageable pageable);

    /** [status, destination, count] for the admin summary. */
    @Query("SELECT e.status, e.destination, COUNT(e) FROM OutboxEvent e GROUP BY e.status, e.destination")
    List<Object[]> countByStatusAndDestination();

    /**
     * FAILED -> PENDING with a fresh retry budget, due now. Only FAILED rows (never PROCESSING:
     * that row belongs to a relay). The previous error stays in last_error for the audit trail.
     * attempts restarts at 0: a stale relay could only match it again after re-climbing to its old
     * value (hours of backoff later), far beyond any realistic late result.
     */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE outbox_events
               SET status          = 'PENDING',
                   attempts        = 0,
                   next_attempt_at = now(),
                   last_error      = left('Requeued by admin ' || :adminId || '. Previous error: '
                                          || coalesce(last_error, '-'), 1000)
             WHERE id = :id
               AND status = 'FAILED'
            """, nativeQuery = true)
    int requeueFailed(@Param("id") UUID id, @Param("adminId") String adminId);

    /** Same as {@link #requeueFailed} for up to {@code limit} FAILED rows, oldest first. */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE outbox_events
               SET status          = 'PENDING',
                   attempts        = 0,
                   next_attempt_at = now(),
                   last_error      = left('Requeued by admin ' || :adminId || '. Previous error: '
                                          || coalesce(last_error, '-'), 1000)
             WHERE id IN (SELECT id
                            FROM outbox_events
                           WHERE status = 'FAILED'
                           ORDER BY updated_at
                           LIMIT :limit
                             FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    int requeueAllFailed(@Param("adminId") String adminId, @Param("limit") int limit);
}
