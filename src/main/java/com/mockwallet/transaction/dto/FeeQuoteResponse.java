package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;

/** total = amount + fee: what leaves the payer's wallet (or bank account, for a cash-in). */
public record FeeQuoteResponse(String transactionType, String currency,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal fee,
                               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal total) {
}
