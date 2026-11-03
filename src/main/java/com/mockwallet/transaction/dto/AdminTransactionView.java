package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AdminTransactionView(UUID transactionId, String type, String status,
                                   @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
                                   @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal feeAmount,
                                   String currency, UUID sourceWalletId, UUID destinationWalletId, UUID initiatedBy,
                                   UUID reversalOfId, String description, Instant createdAt, Instant completedAt) {
}
