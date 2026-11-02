package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One line of the caller's wallet history (one ledger entry + its transaction).
 * direction: OUT = money left this wallet (DEBIT), IN = money arrived (CREDIT).
 * counterparty: masked phone (090****123) or LINKED_BANK for cash-in/out. Never a full name.
 */
public record HistoryItem(
        UUID entryId,
        UUID transactionId,
        String type,
        String status,
        String direction,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balanceAfter,
        String currency,
        String counterparty,
        String description,
        Instant createdAt) {
}
