package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.mockwallet.transaction.entity.LimitRule;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LimitRuleView(UUID id, UUID userId, String transactionType, String limitType, String currency,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal maxAmount,
                            Integer maxCount, boolean active, Instant updatedAt) {

    public static LimitRuleView of(LimitRule r) {
        return new LimitRuleView(r.getId(), r.getUserId(), r.getTransactionType(), r.getLimitType().name(),
                r.getCurrency(), r.getMaxAmount(), r.getMaxCount(), r.isActive(), r.getUpdatedAt());
    }
}
