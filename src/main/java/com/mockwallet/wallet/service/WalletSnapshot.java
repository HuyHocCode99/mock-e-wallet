package com.mockwallet.wallet.service;

import com.mockwallet.wallet.entity.WalletStatus;

import java.math.BigDecimal;
import java.util.UUID;

/** Immutable copy of a wallet's state, taken while the row is locked. */
public record WalletSnapshot(UUID id, UUID userId, String currency, WalletStatus status, BigDecimal balance) {

    public boolean isActive() {
        return status == WalletStatus.ACTIVE;
    }

    /** CLOSED is final: no money may move in or out, not even by an admin reversal (FROZEN may). */
    public boolean isClosed() {
        return status == WalletStatus.CLOSED;
    }
}
