package com.mockwallet.transaction.repository;

import com.mockwallet.transaction.entity.Transaction;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {

    /**
     * SELECT ... FOR UPDATE on one transaction row. Used by reversals so two admins cannot
     * reverse the same transaction twice. Must run inside @Transactional; lock wait is
     * bounded by lock_timeout (5s).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id")
    Optional<Transaction> findByIdForUpdate(@Param("id") UUID id);

    /** The REVERSAL transaction of an original, if it was reversed (uq_tx_reversal_of, V5: at most one). */
    Optional<Transaction> findFirstByReversalOfId(UUID reversalOfId);

    /** What a user already used in a window. Quoted aliases: PostgreSQL lower-cases unquoted ones. */
    interface Usage {
        BigDecimal getTotal();

        long getCount();
    }

    /**
     * Sum and count of the user's COMPLETED transactions of these types in [from, to): reversed
     * ones (status REVERSED) give their room back. Range scan on idx_tx_initiated_by
     * (initiated_by, created_at DESC). Fee is not counted: limits apply to the amount moved.
     */
    @Query(value = """
            SELECT COALESCE(SUM(amount), 0) AS "total", COUNT(*) AS "count"
              FROM transactions
             WHERE initiated_by = :userId
               AND created_at >= :from AND created_at < :to
               AND status = 'COMPLETED'
               AND currency = :currency
               AND type IN (:types)
            """, nativeQuery = true)
    Usage usage(@Param("userId") UUID userId, @Param("currency") String currency,
                @Param("types") Collection<String> types, @Param("from") Instant from, @Param("to") Instant to);
}
