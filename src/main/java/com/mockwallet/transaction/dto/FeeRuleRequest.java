package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.Instant;

/** Admin create/replace of a fee rule. Money values are sent as strings ("10000.0000"). */
public record FeeRuleRequest(
        @NotNull @Pattern(regexp = "CASH_IN|CASH_OUT|TRANSFER") String transactionType,
        @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Pattern(regexp = "FLAT|PERCENT|FLAT_PLUS_PERCENT") String feeType,
        BigDecimal flatAmount,
        BigDecimal percentRate,
        BigDecimal minAmount,
        BigDecimal maxAmount,
        BigDecimal minFee,
        BigDecimal maxFee,
        Boolean active,
        Instant effectiveFrom,
        Instant effectiveTo) {
}
