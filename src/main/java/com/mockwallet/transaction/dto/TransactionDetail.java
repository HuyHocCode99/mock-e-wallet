package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** GET /api/v1/transactions/{id}, seen from the caller's side (direction, counterparty). */
public record TransactionDetail(
        UUID transactionId,
        String type,
        String status,
        String direction,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal feeAmount,
        String currency,
        String counterparty,
        String description,
        Instant createdAt,
        Instant completedAt) {
}
