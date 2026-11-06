package com.mockwallet.transaction.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Built by the controller: senderUserId comes from the JWT, idempotencyKey from the
 * X-Idempotency-Key header. The client never supplies a wallet id (prevents IDOR).
 * expectedFee (optional): the fee the user was shown; a different actual fee gives 409 FEE_CHANGED.
 * It is a precondition, not part of the request identity, so it is not in the idempotency hash.
 */
public record TransferCommand(
        UUID senderUserId,
        String receiverPhone,
        BigDecimal amount,
        String currency,
        String description,
        String idempotencyKey,
        BigDecimal expectedFee) {

    public static final String DEFAULT_CURRENCY = "VND";

    public TransferCommand(UUID senderUserId, String receiverPhone, BigDecimal amount, String currency,
                           String description, String idempotencyKey) {
        this(senderUserId, receiverPhone, amount, currency, description, idempotencyKey, null);
    }

    public TransferCommand {
        if (currency == null || currency.isBlank()) {
            currency = DEFAULT_CURRENCY;
        }
    }
}
