package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Admin view of one transaction with its ledger lines (what a reversal would mirror).
 * reversedByTransactionId: the REVERSAL that undid it, if any.
 */
public record AdminTransactionDetail(AdminTransactionView transaction, List<Line> ledger, UUID reversedByTransactionId) {

    public record Line(UUID walletId, String direction,
                       @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
                       @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balanceAfter) {
    }
}
