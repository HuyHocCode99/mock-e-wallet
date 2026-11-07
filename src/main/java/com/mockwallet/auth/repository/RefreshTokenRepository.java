package com.mockwallet.auth.repository;

import com.mockwallet.auth.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    /** FOR UPDATE: two refreshes with the same token are serialized, so at most one can rotate it. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t where t.tokenHash = :hash")
    Optional<RefreshToken> findByHashForUpdate(@Param("hash") String hash);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE refresh_tokens SET revoked_at = now(), revoke_reason = :reason
             WHERE family_id = :familyId AND revoked_at IS NULL
            """, nativeQuery = true)
    int revokeFamily(@Param("familyId") UUID familyId, @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE refresh_tokens SET revoked_at = now(), revoke_reason = :reason
             WHERE user_id = :userId AND revoked_at IS NULL
            """, nativeQuery = true)
    int revokeAllOfUser(@Param("userId") UUID userId, @Param("reason") String reason);

    /** Rows expired for more than a day (revoked or not): one batch, safe on several instances. */
    @Transactional
    @Modifying
    @Query(value = """
            DELETE FROM refresh_tokens
             WHERE id IN (SELECT id FROM refresh_tokens
                           WHERE expires_at < now() - interval '1 day'
                           ORDER BY expires_at
                           LIMIT :limit
                             FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    int deleteExpiredBatch(@Param("limit") int limit);
}
