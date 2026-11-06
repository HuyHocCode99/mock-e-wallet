package com.mockwallet.transaction.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * userId from the JWT, idempotencyKey from the header. Currency defaults to VND.
 * expectedFee (optional): see TransferCommand.
 */
public record CashCommand(UUID userId, BigDecimal amount, String currency, String description, String idempotencyKey,
                          BigDecimal expectedFee) {

    public CashCommand {
        if (currency == null || currency.isBlank()) {
            currency = TransferCommand.DEFAULT_CURRENCY;
        }
    }

    public CashCommand(UUID userId, BigDecimal amount, String currency, String description, String idempotencyKey) {
        this(userId, amount, currency, description, idempotencyKey, null);
    }
}
