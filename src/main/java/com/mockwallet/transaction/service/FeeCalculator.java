package com.mockwallet.transaction.service;

import com.mockwallet.transaction.entity.FeeType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure fee arithmetic: no Spring, no database, no clock (the caller passes "now"), so it is unit
 * tested directly and gives the same answer for the same inputs.
 *
 * Rule choice: active, same transaction type and currency, effective_from <= now < effective_to,
 * amount in [min_amount, max_amount). Several matches: the most specific band wins (highest
 * min_amount), then the most recent effective_from, then the id (deterministic).
 *
 * Rounding: the raw fee (amount x rate is exact in BigDecimal, but has up to scale 10) is rounded
 * ONCE to scale 4 with HALF_UP, the rule people read on receipts and the one PostgreSQL applies to
 * NUMERIC, so the value checked against the balance is exactly the value stored. min_fee / max_fee
 * are applied after rounding (they are scale-4 values already).
 */
public final class FeeCalculator {

    public static final int MONEY_SCALE = 4;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private FeeCalculator() {
    }

    /** What the calculator needs from a fee_rules row. */
    public record Rule(UUID id, String transactionType, String currency, FeeType feeType, BigDecimal flatAmount,
                       BigDecimal percentRate, BigDecimal minAmount, BigDecimal maxAmount, BigDecimal minFee,
                       BigDecimal maxFee, boolean active, Instant effectiveFrom, Instant effectiveTo) {
    }

    /** fee is never null (zero when no rule applies); ruleId is null in that case. */
    public record Quote(BigDecimal fee, UUID ruleId) {

        public static final Quote NONE = new Quote(BigDecimal.ZERO.setScale(MONEY_SCALE), null);

        public boolean hasFee() {
            return fee.signum() > 0;
        }
    }

    public static Quote quote(List<Rule> rules, String transactionType, String currency, BigDecimal amount, Instant at) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(at, "at");
        return select(rules, transactionType, currency, amount, at)
                .map(r -> new Quote(compute(r, amount), r.id()))
                .orElse(Quote.NONE);
    }

    static Optional<Rule> select(List<Rule> rules, String transactionType, String currency, BigDecimal amount, Instant at) {
        return rules.stream()
                .filter(Rule::active)
                .filter(r -> r.transactionType().equals(transactionType) && r.currency().equals(currency))
                .filter(r -> !r.effectiveFrom().isAfter(at) && (r.effectiveTo() == null || at.isBefore(r.effectiveTo())))
                .filter(r -> amount.compareTo(r.minAmount()) >= 0
                        && (r.maxAmount() == null || amount.compareTo(r.maxAmount()) < 0))
                .max(Comparator.comparing(Rule::minAmount)
                        .thenComparing(Rule::effectiveFrom)
                        .thenComparing(r -> String.valueOf(r.id())));
    }

    static BigDecimal compute(Rule r, BigDecimal amount) {
        BigDecimal raw = switch (r.feeType()) {
            case FLAT -> r.flatAmount();
            case PERCENT -> amount.multiply(r.percentRate());
            case FLAT_PLUS_PERCENT -> r.flatAmount().add(amount.multiply(r.percentRate()));
        };
        BigDecimal fee = raw.setScale(MONEY_SCALE, ROUNDING);
        if (fee.compareTo(r.minFee()) < 0) {
            fee = r.minFee();
        }
        if (r.maxFee() != null && fee.compareTo(r.maxFee()) > 0) {
            fee = r.maxFee();
        }
        return fee.setScale(MONEY_SCALE, ROUNDING);
    }
}
