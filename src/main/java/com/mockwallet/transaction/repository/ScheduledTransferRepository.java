package com.mockwallet.transaction.repository;

import com.mockwallet.transaction.entity.ScheduleStatus;
import com.mockwallet.transaction.entity.ScheduledTransfer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScheduledTransferRepository extends JpaRepository<ScheduledTransfer, UUID>,
        JpaSpecificationExecutor<ScheduledTransfer> {

    /** (id, run time) of a due schedule, as seen when it was claimed. */
    interface Due {
        UUID getId();

        Instant getRunAt();
    }

    /**
     * Step 1 of the scheduler: due ACTIVE schedules, oldest first (idx_sched_due). FOR UPDATE SKIP
     * LOCKED: instances claiming at the same moment get disjoint sets instead of waiting for each other.
     */
    @Transactional
    @Query(value = """
            SELECT id, next_run_at AS "runAt"
              FROM scheduled_transfers
             WHERE status = 'ACTIVE' AND next_run_at <= now()
             ORDER BY next_run_at
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Due> claimDue(@Param("limit") int limit);

    /**
     * Step 2 (inside the run's transaction): the schedule row, locked for the whole run, but only if
     * it is STILL due for this run time. Empty when another instance is running it right now (SKIP
     * LOCKED) or has already handled this run (next_run_at moved on, status changed).
     */
    @Query(value = """
            SELECT * FROM scheduled_transfers
             WHERE id = :id AND status = 'ACTIVE' AND next_run_at = :runAt
               FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<ScheduledTransfer> lockIfStillDue(@Param("id") UUID id, @Param("runAt") Instant runAt);

    /** Same check for recording a failure, but WAITING for a run in progress to finish first. */
    @Query(value = """
            SELECT * FROM scheduled_transfers
             WHERE id = :id AND status = 'ACTIVE' AND next_run_at = :runAt
               FOR UPDATE
            """, nativeQuery = true)
    Optional<ScheduledTransfer> lockForResult(@Param("id") UUID id, @Param("runAt") Instant runAt);

    /** User actions (pause/resume/cancel) wait for a run in progress on this row. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ScheduledTransfer s WHERE s.id = :id AND s.userId = :userId")
    Optional<ScheduledTransfer> findOwnedForUpdate(@Param("id") UUID id, @Param("userId") UUID userId);

    long countByUserIdAndStatusIn(UUID userId, Collection<ScheduleStatus> statuses);

    /** Read model for the owner: one query, receiver phone joined in (no N+1). */
    interface Row {
        UUID getId();

        String getReceiverPhone();
    }

    @Query(value = """
            SELECT s.id AS "id", u.phone AS "receiverPhone"
              FROM scheduled_transfers s
              JOIN wallets w ON w.id = s.destination_wallet_id
              LEFT JOIN users u ON u.id = w.user_id
             WHERE s.user_id = :userId
            """, nativeQuery = true)
    List<Row> receiverPhones(@Param("userId") UUID userId);

    List<ScheduledTransfer> findByUserIdOrderByCreatedAtDesc(UUID userId);

    /** Admin read model: owner and receiver phones of one page of schedules, in one query. */
    interface AdminRow {
        UUID getId();

        String getOwnerPhone();

        String getReceiverPhone();
    }

    @Query(value = """
            SELECT s.id AS "id", ou.phone AS "ownerPhone", ru.phone AS "receiverPhone"
              FROM scheduled_transfers s
              JOIN users ou ON ou.id = s.user_id
              JOIN wallets w ON w.id = s.destination_wallet_id
              LEFT JOIN users ru ON ru.id = w.user_id
             WHERE s.id IN (:ids)
            """, nativeQuery = true)
    List<AdminRow> adminPhones(@Param("ids") Collection<UUID> ids);

    /** Admin cancel: same lock as the owner's actions (waits for a run in progress). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ScheduledTransfer s WHERE s.id = :id")
    Optional<ScheduledTransfer> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Transaction-scoped advisory lock on a string key (Task 20, F4): serializes "count, then insert"
     * quota checks of ONE owner without locking any row; released automatically at commit/rollback.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))", nativeQuery = true)
    int lockQuota(@Param("key") String key);
}
