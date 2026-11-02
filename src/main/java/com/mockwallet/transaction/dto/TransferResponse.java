package com.mockwallet.transaction.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Also stored as JSON in idempotency_keys.response_body and replayed on retries. */
public record TransferResponse(
        UUID transactionId,
        String status,
        BigDecimal amount,
        BigDecimal feeAmount,
        String currency,
        String receiverPhone,
        BigDecimal senderBalanceAfter,
        String description,
        Instant completedAt) {
}
