package com.mockwallet.wallet.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** GET /api/v1/wallet. Money as a string, like every other API response. */
public record WalletView(
        UUID walletId,
        String currency,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balance,
        String status,
        Instant updatedAt) {
}
