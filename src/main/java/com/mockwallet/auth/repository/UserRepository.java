package com.mockwallet.auth.repository;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    Optional<User> findByPhone(String phone);

    boolean existsByPhone(String phone);

    boolean existsByEmail(String email);

    boolean existsByRole(UserRole role);

    /**
     * SELECT ... FOR UPDATE: admin writes (lock/unlock, role) wait for any other writer of this user
     * and then see its committed row. Must run inside @Transactional; wait bounded by lock_timeout.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Compare-and-set of the PIN hash: applied only if the account is still ACTIVE and the hash is
     * still the one the caller read and verified (NULL = no PIN yet). 0 rows = someone else changed
     * the PIN, or the account was locked, meanwhile. The UPDATE waits for a concurrent row lock and
     * re-checks its WHERE on the newest row, so it can never overwrite a newer PIN.
     * flush/clear: a User already loaded in the same persistence context would otherwise keep the
     * old pin_hash in memory (a native UPDATE bypasses it).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE users SET pin_hash = :newHash
             WHERE id = :id
               AND status = 'ACTIVE'
               AND pin_hash IS NOT DISTINCT FROM CAST(:seenHash AS VARCHAR)
            """, nativeQuery = true)
    int updatePinHashIfUnchanged(@Param("id") UUID id, @Param("seenHash") String seenHash,
                                 @Param("newHash") String newHash);
}
