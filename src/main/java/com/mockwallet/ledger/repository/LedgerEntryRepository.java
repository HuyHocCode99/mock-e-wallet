package com.mockwallet.ledger.repository;

import com.mockwallet.ledger.entity.LedgerEntry;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Deliberately extends the bare {@link Repository} marker instead of JpaRepository,
 * so delete/deleteAll/flush-and-modify methods simply do not exist.
 * save/saveAll are backed by SimpleJpaRepository; ids are generated, so they always persist.
 */
public interface LedgerEntryRepository extends Repository<LedgerEntry, UUID> {

    <S extends LedgerEntry> S save(S entry);

    <S extends LedgerEntry> List<S> saveAll(Iterable<S> entries);

    List<LedgerEntry> findByTransactionId(UUID transactionId);

    /**
     * Reconciliation: balance recomputed from the ledger, SUM(CREDIT) - SUM(DEBIT).
     * Must equal wallets.balance for the same wallet.
     */
    @Query(value = """
            SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END), 0)
              FROM ledger_entries
             WHERE wallet_id = :walletId
            """, nativeQuery = true)
    BigDecimal computeBalance(@Param("walletId") UUID walletId);
}
