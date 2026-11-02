package com.mockwallet.wallet.service;

import com.mockwallet.wallet.entity.WalletStatus;

import java.math.BigDecimal;
import java.util.UUID;

/** Immutable copy of a wallet's state, taken while the row is locked. */
public record WalletSnapshot(UUID id, UUID userId, String currency, WalletStatus status, BigDecimal balance) {

    public boolean isActive() {
        return status == WalletStatus.ACTIVE;
    }
}
