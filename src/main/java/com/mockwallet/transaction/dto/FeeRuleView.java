package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.mockwallet.transaction.entity.FeeRule;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FeeRuleView(UUID id, String transactionType, String currency, String feeType,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal flatAmount,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal percentRate,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal minAmount,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal maxAmount,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal minFee,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal maxFee,
                          boolean active, Instant effectiveFrom, Instant effectiveTo, Instant updatedAt) {

    public static FeeRuleView of(FeeRule r) {
        return new FeeRuleView(r.getId(), r.getTransactionType(), r.getCurrency(), r.getFeeType().name(),
                r.getFlatAmount(), r.getPercentRate(), r.getMinAmount(), r.getMaxAmount(), r.getMinFee(), r.getMaxFee(),
                r.isActive(), r.getEffectiveFrom(), r.getEffectiveTo(), r.getUpdatedAt());
    }
}
