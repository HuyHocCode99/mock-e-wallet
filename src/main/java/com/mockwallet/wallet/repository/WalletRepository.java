package com.mockwallet.wallet.repository;

import com.mockwallet.wallet.entity.Wallet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface WalletRepository extends JpaRepository<Wallet, UUID> {

    /**
     * <b>NON-LOCKING read — for display only.</b>
     * <p>
     * Never use the returned wallet in a balance-changing flow (cash-in, cash-out,
     * transfer, reversal): another transaction can change the row right after this
     * read, which leads to lost updates or negative balances. Balance changes must
     * use {@link #findIdByUserIdAndCurrency} then {@link #findByIdForUpdate}.
     */
    Optional<Wallet> findByUserIdAndCurrency(UUID userId, String currency);

    /**
     * Resolves the wallet id WITHOUT loading the entity, so that the first load of the
     * Wallet in this persistence context is the locked one from {@link #findByIdForUpdate}.
     */
    @Query("select w.id from Wallet w where w.userId = :userId and w.currency = :currency")
    Optional<UUID> findIdByUserIdAndCurrency(@Param("userId") UUID userId,
                                             @Param("currency") String currency);

    /** Id of a SYSTEM wallet (e.g. SYSTEM_CASH) by its code, without loading the entity. */
    @Query("select w.id from Wallet w where w.systemCode = :systemCode")
    Optional<UUID> findIdBySystemCode(@Param("systemCode") String systemCode);

    /**
     * SELECT ... FOR UPDATE. Must be called inside @Transactional; the row stays locked
     * until commit/rollback. Lock wait is bounded by lock_timeout (5s), set per connection
     * in application.yml (PostgreSQL's FOR UPDATE has no per-statement wait timeout).
     * A timeout surfaces as PessimisticLockingFailureException -> 409 RESOURCE_BUSY.
     * <p>
     * When locking several wallets in one transaction, lock them in ascending id order
     * to avoid deadlocks (A->B and B->A transfers running at the same time).
     * <p>
     * If the Wallet is already managed in the current persistence context, Hibernate
     * returns that instance without refreshing it, so do not load it before this call.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Wallet w where w.id = :id")
    Optional<Wallet> findByIdForUpdate(@Param("id") UUID id);
}
