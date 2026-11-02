package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Also stored as JSON in idempotency_keys.response_body and replayed on retries.
 * Money is serialized as a STRING ("300.5000"): JSON numbers become doubles in many
 * clients (JS, Dart) and when re-read from JSONB, which would change or round amounts.
 */
public record TransferResponse(
        UUID transactionId,
        String status,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal feeAmount,
        String currency,
        String receiverPhone,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal senderBalanceAfter,
        String description,
        Instant completedAt) {
}
