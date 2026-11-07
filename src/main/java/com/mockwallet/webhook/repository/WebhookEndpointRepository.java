package com.mockwallet.webhook.repository;

import com.mockwallet.webhook.entity.WebhookEndpoint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, UUID> {

    List<WebhookEndpoint> findByUserIdOrderByCreatedAtAsc(UUID userId);

    long countByUserId(UUID userId);

    Optional<WebhookEndpoint> findByIdAndUserId(UUID id, UUID userId);

    /**
     * Called inside the MONEY transaction. FOR KEY SHARE: the outbox row about to reference this
     * endpoint (FK) cannot lose it to a concurrent DELETE, which needs FOR UPDATE and therefore
     * waits for the payment to commit (then deletes that new row too). KEY SHARE does not
     * conflict with other payments nor with counter/secret updates. Uses idx_webhook_user.
     */
    @Query(value = """
            SELECT * FROM webhook_endpoints
             WHERE user_id IN (:userIds) AND is_active
               FOR KEY SHARE
            """, nativeQuery = true)
    List<WebhookEndpoint> findActiveByUserIdsForKeyShare(@Param("userIds") Collection<UUID> userIds);

    /** Before a delete: blocks new references (see above) until this transaction ends. */
    @Query(value = "SELECT * FROM webhook_endpoints WHERE id = :id AND user_id = :userId FOR UPDATE", nativeQuery = true)
    Optional<WebhookEndpoint> findOwnedForUpdate(@Param("id") UUID id, @Param("userId") UUID userId);

    @Transactional
    @Modifying
    @Query(value = """
            UPDATE webhook_endpoints
               SET consecutive_failures = 0,
                   last_success_at      = now()
             WHERE id = :id
            """, nativeQuery = true)
    int recordSuccess(@Param("id") UUID id);

    /**
     * One more consecutive failure; reaching {@code threshold} switches the endpoint off.
     * @return the new consecutive_failures (empty if the endpoint was deleted meanwhile)
     */
    @Transactional
    @Query(value = """
            UPDATE webhook_endpoints
               SET consecutive_failures = consecutive_failures + 1,
                   last_failure_at      = now(),
                   is_active            = CASE WHEN consecutive_failures + 1 >= :threshold THEN FALSE ELSE is_active END
             WHERE id = :id
            RETURNING consecutive_failures
            """, nativeQuery = true)
    List<Integer> recordFailure(@Param("id") UUID id, @Param("threshold") int threshold);

    /**
     * Transaction-scoped advisory lock on a string key (Task 20, F4): serializes "count, then insert"
     * quota checks of ONE owner without locking any row; released automatically at commit/rollback.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))", nativeQuery = true)
    int lockQuota(@Param("key") String key);
}
