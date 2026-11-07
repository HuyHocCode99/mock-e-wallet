package com.mockwallet.transaction.repository;

import com.mockwallet.transaction.entity.LimitRule;
import com.mockwallet.transaction.entity.LimitType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LimitRuleRepository extends JpaRepository<LimitRule, UUID> {

    /** Active defaults and this user's overrides for the given transaction types (incl. ALL). */
    @Query("""
            SELECT r FROM LimitRule r
             WHERE r.active = true AND r.currency = :currency AND r.transactionType IN :types
               AND (r.userId IS NULL OR r.userId = :userId)
            """)
    List<LimitRule> findApplicable(@Param("userId") UUID userId, @Param("currency") String currency,
                                   @Param("types") Collection<String> types);

    /** Admin listing: defaults (userId null) or one user's overrides. */
    @Query("""
            SELECT r FROM LimitRule r
             WHERE (:userId IS NULL AND r.userId IS NULL) OR r.userId = :userId
             ORDER BY r.transactionType, r.limitType
            """)
    List<LimitRule> findForAdmin(@Param("userId") UUID userId);

    /** Same slot as uq_limit_default / uq_limit_user (active rules only). */
    @Query("""
            SELECT COUNT(r) > 0 FROM LimitRule r
             WHERE r.active = true AND r.transactionType = :type AND r.limitType = :limitType
               AND r.currency = :currency
               AND ((:userId IS NULL AND r.userId IS NULL) OR r.userId = :userId)
               AND (:excludeId IS NULL OR r.id <> :excludeId)
            """)
    boolean activeSlotTaken(@Param("userId") UUID userId, @Param("type") String transactionType,
                            @Param("limitType") LimitType limitType, @Param("currency") String currency,
                            @Param("excludeId") UUID excludeId);

    /** Admin edits lock the rule row: two admins editing it at once are serialized (Task 20, F7). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from LimitRule r where r.id = :id")
    Optional<LimitRule> findByIdForUpdate(@Param("id") UUID id);
}
