package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.util.UUID;

/** userId null = default rule for everybody; set = override for that user. */
public record LimitRuleRequest(
        UUID userId,
        @NotNull @Pattern(regexp = "CASH_IN|CASH_OUT|TRANSFER|ALL") String transactionType,
        @NotNull @Pattern(regexp = "PER_TRANSACTION|DAILY|MONTHLY") String limitType,
        @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull BigDecimal maxAmount,
        Integer maxCount,
        Boolean active) {
}
