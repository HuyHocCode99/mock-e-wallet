package com.mockwallet.transaction.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Built by the controller: senderUserId comes from the JWT, idempotencyKey from the
 * X-Idempotency-Key header. The client never supplies a wallet id (prevents IDOR).
 */
public record TransferCommand(
        UUID senderUserId,
        String receiverPhone,
        BigDecimal amount,
        String currency,
        String description,
        String idempotencyKey) {

    public static final String DEFAULT_CURRENCY = "VND";

    public TransferCommand {
        if (currency == null || currency.isBlank()) {
            currency = DEFAULT_CURRENCY;
        }
    }
}
