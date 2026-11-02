package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ReversalResponse(
        UUID reversalTransactionId,
        UUID originalTransactionId,
        String originalStatus,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        String currency,
        String reason,
        UUID reversedBy,
        Instant reversedAt) {
}
