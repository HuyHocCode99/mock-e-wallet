package com.mockwallet.transaction.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** userId from the JWT, idempotencyKey from the header. Currency defaults to VND. */
public record CashCommand(UUID userId, BigDecimal amount, String currency, String description, String idempotencyKey) {

    public CashCommand {
        if (currency == null || currency.isBlank()) {
            currency = TransferCommand.DEFAULT_CURRENCY;
        }
    }
}
