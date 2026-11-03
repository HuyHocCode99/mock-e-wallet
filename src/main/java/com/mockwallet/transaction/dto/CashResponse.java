package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Stored in idempotency_keys and replayed on retries. Money as strings (see TransferResponse). */
public record CashResponse(
        UUID transactionId,
        String type,
        String status,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal feeAmount,
        String currency,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balanceAfter,
        String description,
        Instant completedAt) {
}
