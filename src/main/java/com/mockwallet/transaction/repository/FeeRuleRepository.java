package com.mockwallet.transaction.repository;

import com.mockwallet.transaction.entity.FeeRule;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FeeRuleRepository extends JpaRepository<FeeRule, UUID> {

    /** Candidates only (idx_fee_lookup); band and time window are decided by the pure FeeCalculator. */
    @Query("""
            SELECT r FROM FeeRule r
             WHERE r.active = true AND r.transactionType = :type AND r.currency = :currency
            """)
    List<FeeRule> findActive(@Param("type") String transactionType, @Param("currency") String currency);

    List<FeeRule> findAllByOrderByTransactionTypeAscMinAmountAscEffectiveFromDesc();

    /** Admin edits lock the rule row: two admins editing it at once are serialized (Task 20, F7). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from FeeRule r where r.id = :id")
    Optional<FeeRule> findByIdForUpdate(@Param("id") UUID id);
}
