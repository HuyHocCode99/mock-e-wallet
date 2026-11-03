package com.mockwallet.transaction.dto;

import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** All optional. from inclusive, to exclusive. walletId matches source OR destination. */
public record TransactionSearchCriteria(Instant from, Instant to, TransactionType type, TransactionStatus status,
                                        UUID walletId, BigDecimal minAmount, BigDecimal maxAmount) {
}
