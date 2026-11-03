package com.mockwallet.wallet.service;

import com.mockwallet.wallet.dto.WalletView;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Balance-changing API of the wallet module. Every method that touches a balance
 * must run inside the caller's transaction (propagation MANDATORY).
 */
public interface WalletService {

    /**
     * Creates an empty USER wallet (balance 0) and returns its id. Runs in the caller's
     * transaction, so registration creates user + wallet atomically.
     */
    UUID createWallet(UUID userId, String currency);

    String SYSTEM_CASH = "SYSTEM_CASH";
    String SYSTEM_FEE = "SYSTEM_FEE";

    /**
     * Id of a SYSTEM wallet, cached at startup. Only the id is cached, never the balance:
     * the balance must always be read after locking via {@link #lockInOrder}.
     */
    UUID getSystemWalletId(String systemCode);

    /**
     * Read-only view for display (GET /api/v1/wallet). Not locked: the balance can change
     * right after it is read, so never use it to decide a balance change.
     */
    WalletView getWalletView(UUID userId, String currency);

    /** Same as {@link #getWalletView} but empty instead of an exception (e.g. admin accounts without a wallet). */
    java.util.Optional<WalletView> findWalletView(UUID userId, String currency);

    /** Id of the user's wallet in this currency, without loading the entity. */
    UUID getWalletId(UUID userId, String currency);

    /**
     * SELECT ... FOR UPDATE each wallet, one query per wallet, in a single global order
     * (ascending UUID string = PostgreSQL uuid order). Returns snapshots keyed by id.
     */
    Map<UUID, WalletSnapshot> lockInOrder(Collection<UUID> walletIds);

    /** Debits a wallet already locked by {@link #lockInOrder}. Returns balance_after. */
    BigDecimal debit(UUID walletId, BigDecimal amount);

    /** Credits a wallet already locked by {@link #lockInOrder}. Returns balance_after. */
    BigDecimal credit(UUID walletId, BigDecimal amount);
}
