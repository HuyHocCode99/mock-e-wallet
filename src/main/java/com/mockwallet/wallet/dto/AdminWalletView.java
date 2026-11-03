package com.mockwallet.wallet.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AdminWalletView(UUID walletId, UUID userId, String walletType, String systemCode, String currency,
                              @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balance,
                              String status, Instant updatedAt) {
}
